#!/usr/bin/env bash
# End-to-end check of the running docker compose stack:
#   - the dashboard is served
#   - a key created through the admin API works through nginx, which spreads requests over BOTH gateways
#   - the limit of 10 per 10s on /api/search is shared between the two gateways
#   - Prometheus is scraping the gateways and Grafana has the provisioned dashboard
set -euo pipefail

BASE="${BASE_URL:-http://localhost:8080}"
PROM="${PROMETHEUS_URL:-http://localhost:9090}"
GRAFANA="${GRAFANA_URL:-http://localhost:3000}"
PASSWORD="${GATEKEEPER_ADMIN_PASSWORD:-admin}"

json() { python3 -c "import sys, json; print(json.load(sys.stdin)$1)"; }
fail() { echo "SMOKE TEST FAILED: $*" >&2; exit 1; }

echo "dashboard"
curl -fsS "$BASE/" | grep -qi "gatekeeper" || fail "dashboard not served"

echo "admin login and key creation"
TOKEN=$(curl -fsS -X POST "$BASE/admin/login" -H 'Content-Type: application/json' \
  -d "{\"username\":\"admin\",\"password\":\"$PASSWORD\"}" | json '["token"]')
KEY=$(curl -fsS -X POST "$BASE/admin/keys" -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -d '{"name":"smoke","userId":"smoke-user"}' | json '["key"]')

echo "14 requests against a limit of 10"
ALLOWED=0; BLOCKED=0; INSTANCES=""
for i in $(seq 1 14); do
  CODE=$(curl -s -o /dev/null -D /tmp/gk-headers -w '%{http_code}' -H "X-API-Key: $KEY" "$BASE/api/search/hello")
  INSTANCES="$INSTANCES $(grep -i '^x-gatekeeper-instance:' /tmp/gk-headers | tr -d '\r' | awk '{print $2}')"
  if [ "$CODE" = "200" ]; then ALLOWED=$((ALLOWED+1)); elif [ "$CODE" = "429" ]; then BLOCKED=$((BLOCKED+1)); else fail "unexpected status $CODE"; fi
done
echo "allowed=$ALLOWED blocked=$BLOCKED instances:$INSTANCES"
[ "$ALLOWED" = "10" ] || fail "expected 10 allowed, got $ALLOWED"
[ "$BLOCKED" = "4" ] || fail "expected 4 blocked, got $BLOCKED"
echo "$INSTANCES" | grep -q "gateway-1" || fail "gateway-1 never answered"
echo "$INSTANCES" | grep -q "gateway-2" || fail "gateway-2 never answered"

echo "request without a key is rejected"
[ "$(curl -s -o /dev/null -w '%{http_code}' "$BASE/api/search/hello")" = "401" ] || fail "expected 401 without a key"

echo "prometheus is scraping both gateways"
for attempt in $(seq 1 24); do
  UP=$(curl -fsS "$PROM/api/v1/query?query=count(up%7Bjob%3D%22gatekeeper%22%7D%3D%3D1)" | json '["data"]["result"][0]["value"][1]' 2>/dev/null || echo 0)
  [ "$UP" = "2" ] && break
  sleep 5
done
[ "$UP" = "2" ] || fail "expected 2 gateways up in Prometheus, got $UP"
for attempt in $(seq 1 12); do
  BLOCKED_METRIC=$(curl -fsS "$PROM/api/v1/query?query=sum(gatekeeper_requests_total%7Bresult%3D%22blocked%22%7D)" | json '["data"]["result"][0]["value"][1]' 2>/dev/null || echo 0)
  [ "${BLOCKED_METRIC%.*}" -ge 4 ] 2>/dev/null && break
  sleep 5
done
[ "${BLOCKED_METRIC%.*}" -ge 4 ] 2>/dev/null || fail "gatekeeper_requests_total{result=blocked} did not reach 4 (got $BLOCKED_METRIC)"

echo "grafana has the provisioned dashboard"
for attempt in $(seq 1 12); do
  if curl -fsS -u admin:admin "$GRAFANA/api/search?query=Gatekeeper" | grep -q "Gatekeeper overview"; then FOUND=1; break; fi
  sleep 5
done
[ "${FOUND:-0}" = "1" ] || fail "Grafana dashboard 'Gatekeeper overview' not found"

echo "SMOKE TEST PASSED"
