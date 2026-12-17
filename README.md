# Gatekeeper

[![CI](https://github.com/MansiNataraj/gatekeeper/actions/workflows/ci.yml/badge.svg)](https://github.com/MansiNataraj/gatekeeper/actions/workflows/ci.yml)

A rate-limiting API gateway. Clients call it with an API key, it enforces per-key and per-user limits, and it proxies allowed requests to the upstream service. Limit state lives in Redis and is updated by atomic Lua scripts, so several gateway instances enforce one shared limit. A React dashboard shows live traffic and manages keys and limits.

## Features
- Per-API-key and per-user limits, configurable per route
- Two algorithms: token bucket (bursts allowed) and sliding window (strict, no boundary bursts)
- Atomic Lua scripts in Redis, correct across multiple gateway instances
- Documented behaviour when Redis is down: fail open or fail closed, per route
- Admin API protected by JWT: create and revoke API keys, change limits at runtime
- Micrometer metrics at `/actuator/prometheus`, with a provisioned Grafana dashboard
- React (Vite) dashboard: live requests per second, blocked requests, top consumers, key management

## Stack
Java 21, Spring Boot 3, Redis 7 (Lua), Micrometer, Prometheus, Grafana, nginx, React + Vite, JUnit 5, Testcontainers, k6, GitHub Actions

## Architecture

```mermaid
flowchart LR
    client([Client]) -->|X-API-Key| nginx
    admin([Admin]) -->|JWT| nginx
    nginx -->|round robin| g1[Gateway 1]
    nginx -->|round robin| g2[Gateway 2]
    nginx -->|serves| dash[React dashboard]
    g1 <-->|Lua scripts, keys, stats| redis[(Redis)]
    g2 <-->|Lua scripts, keys, stats| redis
    g1 -->|allowed requests| up[Upstream service]
    g2 -->|allowed requests| up
    prom[Prometheus] -->|scrape /actuator/prometheus| g1
    prom -->|scrape| g2
    graf[Grafana] --> prom
```

Request path inside a gateway: match the route by path prefix, look up the API key, check the key limit, check the user limit, then proxy. A request that exceeds a limit gets `429` with `Retry-After`; a missing or revoked key gets `401`.

## Run with Docker Compose

```bash
docker compose up --build
```

| What | Where |
|---|---|
| Dashboard and API (via nginx, two gateways behind it) | http://localhost:8080 (admin / admin) |
| Grafana (dashboard "Gatekeeper overview") | http://localhost:3000 |
| Prometheus | http://localhost:9090 |

The default admin password and JWT secret are for local use only. Set `GATEKEEPER_ADMIN_PASSWORD` and `GATEKEEPER_JWT_SECRET` to change them.

Try it:

```bash
TOKEN=$(curl -s localhost:8080/admin/login -H 'Content-Type: application/json' \
  -d '{"username":"admin","password":"admin"}' | jq -r .token)
KEY=$(curl -s localhost:8080/admin/keys -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -d '{"name":"demo","userId":"me"}' | jq -r .key)

# /api/search allows 10 requests per 10 seconds per key; the 11th gets 429
for i in $(seq 1 12); do curl -s -o /dev/null -w '%{http_code}\n' -H "X-API-Key: $KEY" localhost:8080/api/search/hello; done
```

The `X-Gatekeeper-Instance` response header shows which gateway answered, so you can see both instances sharing one limit.

### Routes

Defined in `src/main/resources/application.yml`.

| Route | Per key | Per user | If Redis is down |
|---|---|---|---|
| `/api/orders` | token bucket, 20 per 10s, burst 20 | sliding window, 60 per 60s | fail open |
| `/api/search` | sliding window, 10 per 10s | none | fail closed |
| `/api/bench/token-bucket` | token bucket, 100000 per 1s | none | fail open |
| `/api/bench/sliding-window` | sliding window, 2000 per 1s | none | fail open |

The two bench routes exist so a load test measures the gateway and not the limiter.

## Admin API

All endpoints except login need `Authorization: Bearer <token>`.

| Method and path | Purpose |
|---|---|
| `POST /admin/login` | `{username, password}` returns a JWT |
| `GET /admin/keys` | list keys (hash only, never the raw key) |
| `POST /admin/keys` | `{name, userId}` creates a key; the raw key is in the response once |
| `DELETE /admin/keys/{id}` | revoke a key |
| `GET /admin/routes` | routes with default, overridden and effective limits |
| `PUT /admin/routes/{id}/limits` | `{key: {...}, user: {...}}` replaces limits at runtime, on all instances |
| `DELETE /admin/routes/{id}/limits` | back to the configured limits |
| `GET /admin/stats` | last 60 seconds of traffic and the top consumers |

A limit looks like `{"algorithm": "TOKEN_BUCKET", "limit": 20, "windowSeconds": 10, "burst": 20}`. For both algorithms it means "`limit` requests per `windowSeconds`"; `burst` only applies to the token bucket.

## Design decisions

**Why Lua in Redis.** A limiter has to read state, decide and write state as one step. Done as separate Redis calls from the gateway, two instances can both read "one slot left" and both let a request through. A Lua script runs atomically inside Redis, so the check-and-update cannot interleave with another instance's. The scripts also read the time from Redis (`TIME`) instead of the gateway, so gateway clocks do not need to agree. The concurrency tests check this: 600 simultaneous attempts, some through a second instance with its own connection, admit exactly the limit.

**Token bucket or sliding window.** The token bucket stores two numbers per key, so it is cheap at any limit, and it lets a client burst up to the bucket size and then settle at the refill rate. That suits endpoints where short spikes are normal. The sliding window keeps one timestamp per request inside the window, so memory and work grow with the limit, but it enforces "at most N in any window" exactly, with no double burst at a window boundary (a fixed window allows N just before the boundary and N just after). It suits endpoints where the limit is a hard rule. Both are available on every route.

**Per key and per user.** Every request counts against the key's limit and, if the route has one, the user's limit, which all keys owned by that user share. The key limit is checked first. If the user limit then denies the request, the key's token or slot is not given back. That slightly over-counts the key, which is the safe direction.

**When Redis is down.** The limiter calls fail fast (500 ms timeout) and then the route's failure mode applies:
- *Fail open*: the request is proxied without being counted and gets `X-RateLimit-Status: degraded`. Availability wins, but limits are not enforced until Redis returns. Counted in `gatekeeper_requests_total{result="degraded"}` and `gatekeeper_redis_errors_total`.
- *Fail closed*: the request gets `503` with `Retry-After`. Protection wins, but an outage of Redis becomes an outage of that route.

The global default is `GATEKEEPER_REDIS_FAILURE_MODE`; a route can override it with `failure-mode`. In the sample config `/api/search` fails closed and the others fail open. API keys also live in Redis, so each gateway caches validated keys in memory (5 seconds, and up to 10 minutes during an outage). A key that was never seen by that instance cannot be verified while Redis is down and gets `503` in both modes. The price of the cache is that a revoked key keeps working on other instances for up to 5 seconds.

**Dashboard stats.** Gateways count requests in memory and flush to Redis once a second, so the hot path makes no extra Redis calls for stats. Counts that were not flushed when Redis went down are lost; the Prometheus metrics are not affected.

## Tests

```bash
./mvnw test      # unit tests, no Docker needed
./mvnw verify    # also runs the integration tests, which start a real Redis with Testcontainers (needs Docker)
```

- Unit tests: limiter argument handling per algorithm, fail-open and fail-closed behaviour, route matching, limit validation, JWT handling.
- Testcontainers integration tests against real Redis: each algorithm's behaviour over time (burst, refill, window sliding, no boundary burst), and `ConcurrencyIT`, which fires 600 parallel checks and asserts exactly the limit is admitted, including from two separate gateway connections.
- `GatewayIT` runs the full gateway over HTTP: authentication, proxying, per-key and per-user limits, runtime limit changes, key revocation, stats, and 300 parallel requests against a limit of 10.
- CI also builds the dashboard and starts the whole Docker Compose stack for a smoke test (`scripts/smoke.sh`): both gateways share one limit, Prometheus scrapes both, Grafana has its dashboard.

## Benchmarks

Not measured yet. Run the load test on your own machine and fill in the table. Do not copy numbers from anywhere else.

```bash
docker compose up -d --build
./loadtest/run-benchmarks.sh      # needs k6 and jq; prints one table row per scenario
```

A single scenario by hand:

```bash
k6 run -e BASE_URL=http://localhost:8080 -e ROUTE=/api/bench/token-bucket -e RATE=500 -e DURATION=30s loadtest/k6-gatekeeper.js
```

| Route | Algorithm | Target RPS | Achieved RPS | p50 (ms) | p95 (ms) | p99 (ms) | Allowed | Blocked (429) | Error rate |
|---|---|---|---|---|---|---|---|---|---|
| /api/bench/token-bucket | Token bucket | 200 | | | | | | | |
| /api/bench/sliding-window | Sliding window | 200 | | | | | | | |
| /api/bench/token-bucket | Token bucket | 500 | | | | | | | |
| /api/bench/sliding-window | Sliding window | 500 | | | | | | | |
| /api/bench/token-bucket | Token bucket | 1000 | | | | | | | |
| /api/bench/sliding-window | Sliding window | 1000 | | | | | | | |

When you record results, also note the machine (CPU, RAM) and that everything ran on one host in Docker, since that decides what the numbers mean.

## Development

```bash
docker run -d -p 6379:6379 redis:7-alpine
GATEKEEPER_ADMIN_PASSWORD=admin GATEKEEPER_JWT_SECRET=local-dev-only-secret-change-me-0123456789 ./mvnw spring-boot:run
node sample-upstream/server.js                      # the sample upstream on :9000
cd frontend && npm install && npm run dev           # dashboard on :5173, proxied to :8080
```
