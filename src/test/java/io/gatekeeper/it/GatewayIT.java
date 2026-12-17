package io.gatekeeper.it;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;

import io.gatekeeper.limiter.RedisSupport;

/**
 * The whole gateway, running for real: the Spring app, a real Redis (Testcontainers) and a tiny
 * in-process upstream. Talks to it over HTTP like a client would.
 */
// @SpringBootTest switches metrics export off by default, which also removes /actuator/prometheus.
@AutoConfigureObservability
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class GatewayIT {

    private static final HttpServer UPSTREAM;
    private static final AtomicInteger UPSTREAM_HITS = new AtomicInteger();

    static {
        try {
            UPSTREAM = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        UPSTREAM.createContext("/", exchange -> {
            UPSTREAM_HITS.incrementAndGet();
            String body = "path=" + exchange.getRequestURI()
                    + ";xapikey=" + exchange.getRequestHeaders().getFirst("X-API-Key")
                    + ";user=" + exchange.getRequestHeaders().getFirst("X-Gatekeeper-User");
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("X-From-Upstream", "yes");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        UPSTREAM.start();
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.data.redis.host", RedisSupport::host);
        registry.add("spring.data.redis.port", RedisSupport::port);
        registry.add("SAMPLE_UPSTREAM_URL", () -> "http://127.0.0.1:" + UPSTREAM.getAddress().getPort());
        registry.add("gatekeeper.admin.password", () -> "test-password");
        registry.add("gatekeeper.admin.jwt-secret", () -> "integration-test-secret-at-least-32-characters");
        // no caching, so revocations and limit changes take effect on the very next request
        registry.add("gatekeeper.key-cache-ttl-ms", () -> "0");
        registry.add("gatekeeper.limits-cache-ttl-ms", () -> "0");
    }

    @LocalServerPort
    int port;

    private final HttpClient http = HttpClient.newHttpClient();
    private final ObjectMapper json = new ObjectMapper();
    private String adminToken;

    @BeforeEach
    void login() throws Exception {
        HttpResponse<String> response = send("POST", "/admin/login", null, null,
                "{\"username\":\"admin\",\"password\":\"test-password\"}");
        assertThat(response.statusCode()).isEqualTo(200);
        adminToken = json.readTree(response.body()).get("token").asText();
    }

    @AfterEach
    void resetOverrides() throws Exception {
        send("DELETE", "/admin/routes/orders/limits", adminToken, null, null);
        send("DELETE", "/admin/routes/search/limits", adminToken, null, null);
    }

    // ---- helpers -------------------------------------------------------------------------------------------

    private HttpResponse<String> send(String method, String path, String bearer, String apiKey, String body)
            throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path));
        if (bearer != null) {
            request.header("Authorization", "Bearer " + bearer);
        }
        if (apiKey != null) {
            request.header("X-API-Key", apiKey);
        }
        if (body != null) {
            request.header("Content-Type", "application/json");
        }
        request.method(method, body == null
                ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body));
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private record NewKey(String id, String key) {
    }

    private NewKey createKey(String name, String userId) throws Exception {
        HttpResponse<String> response = send("POST", "/admin/keys", adminToken, null,
                "{\"name\":\"" + name + "\",\"userId\":\"" + userId + "\"}");
        assertThat(response.statusCode()).isEqualTo(201);
        JsonNode node = json.readTree(response.body());
        return new NewKey(node.get("info").get("id").asText(), node.get("key").asText());
    }

    private int status(String path, String apiKey) throws Exception {
        return send("GET", path, null, apiKey, null).statusCode();
    }

    // ---- authentication ------------------------------------------------------------------------------------

    @Test
    void requestsWithoutAnApiKeyAreRejected() throws Exception {
        HttpResponse<String> response = send("GET", "/api/search/x", null, null, null);

        assertThat(response.statusCode()).isEqualTo(401);
        assertThat(response.body()).contains("missing_api_key");
    }

    @Test
    void unknownApiKeyIsRejected() throws Exception {
        assertThat(status("/api/search/x", "gk_not_a_real_key")).isEqualTo(401);
    }

    @Test
    void unknownRouteIs404() throws Exception {
        NewKey key = createKey("nowhere", "user-404");

        assertThat(status("/does/not/exist", key.key())).isEqualTo(404);
    }

    @Test
    void adminApiNeedsAToken() throws Exception {
        assertThat(send("GET", "/admin/keys", null, null, null).statusCode()).isEqualTo(401);
        assertThat(send("GET", "/admin/keys", "garbage", null, null).statusCode()).isEqualTo(401);
        assertThat(send("GET", "/admin/stats", null, null, null).statusCode()).isEqualTo(401);
    }

    @Test
    void wrongAdminPasswordIsRejected() throws Exception {
        HttpResponse<String> response = send("POST", "/admin/login", null, null,
                "{\"username\":\"admin\",\"password\":\"wrong\"}");

        assertThat(response.statusCode()).isEqualTo(401);
    }

    // ---- proxying and headers ------------------------------------------------------------------------------

    @Test
    void validKeyIsProxiedWithPrefixStrippedAndSecretsRemoved() throws Exception {
        NewKey key = createKey("proxy-test", "user-proxy");

        HttpResponse<String> response = send("GET", "/api/search/items?q=1", null, key.key(), null);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("path=/items?q=1");
        assertThat(response.body()).contains("xapikey=null");
        assertThat(response.body()).contains("user=user-proxy");
        assertThat(response.headers().firstValue("X-From-Upstream")).contains("yes");
        assertThat(response.headers().firstValue("X-RateLimit-Limit")).contains("10");
        assertThat(response.headers().firstValue("X-RateLimit-Remaining")).contains("9");
        assertThat(response.headers().firstValue("X-Gatekeeper-Instance")).isPresent();
    }

    // ---- limiting ------------------------------------------------------------------------------------------

    @Test
    void eleventhRequestOnTheSearchRouteIsBlockedWithRetryAfter() throws Exception {
        NewKey key = createKey("limit-test", "user-limit");

        for (int i = 0; i < 10; i++) {
            assertThat(status("/api/search/x", key.key())).isEqualTo(200);
        }
        HttpResponse<String> blocked = send("GET", "/api/search/x", null, key.key(), null);

        assertThat(blocked.statusCode()).isEqualTo(429);
        assertThat(blocked.headers().firstValue("Retry-After")).isPresent();
        assertThat(blocked.headers().firstValue("X-RateLimit-Scope")).contains("key");
        assertThat(blocked.body()).contains("rate_limit_exceeded");
    }

    @Test
    void oneKeyBeingLimitedDoesNotAffectAnother() throws Exception {
        NewKey noisy = createKey("noisy", "user-noisy");
        NewKey quiet = createKey("quiet", "user-quiet");
        for (int i = 0; i < 11; i++) {
            status("/api/search/x", noisy.key());
        }

        assertThat(status("/api/search/x", noisy.key())).isEqualTo(429);
        assertThat(status("/api/search/x", quiet.key())).isEqualTo(200);
    }

    @Test
    void userLimitIsSharedByAllOfThatUsersKeys() throws Exception {
        // orders: per-key token bucket (20) plus a per-user limit, which we tighten to 3 per minute
        HttpResponse<String> set = send("PUT", "/admin/routes/orders/limits", adminToken, null,
                "{\"user\":{\"algorithm\":\"SLIDING_WINDOW\",\"limit\":3,\"windowSeconds\":60}}");
        assertThat(set.statusCode()).isEqualTo(200);
        NewKey first = createKey("shared-1", "user-shared");
        NewKey second = createKey("shared-2", "user-shared");

        assertThat(status("/api/orders/1", first.key())).isEqualTo(200);
        assertThat(status("/api/orders/1", second.key())).isEqualTo(200);
        assertThat(status("/api/orders/1", first.key())).isEqualTo(200);

        HttpResponse<String> blocked = send("GET", "/api/orders/1", null, second.key(), null);
        assertThat(blocked.statusCode()).isEqualTo(429);
        assertThat(blocked.headers().firstValue("X-RateLimit-Scope")).contains("user");
    }

    @Test
    void limitsCanBeChangedAtRuntimeAndReset() throws Exception {
        HttpResponse<String> set = send("PUT", "/admin/routes/search/limits", adminToken, null,
                "{\"key\":{\"algorithm\":\"SLIDING_WINDOW\",\"limit\":2,\"windowSeconds\":60}}");
        assertThat(set.statusCode()).isEqualTo(200);
        NewKey tight = createKey("tight", "user-tight");

        assertThat(status("/api/search/x", tight.key())).isEqualTo(200);
        assertThat(status("/api/search/x", tight.key())).isEqualTo(200);
        assertThat(status("/api/search/x", tight.key())).isEqualTo(429);

        send("DELETE", "/admin/routes/search/limits", adminToken, null, null);
        NewKey relaxed = createKey("relaxed", "user-relaxed");
        for (int i = 0; i < 10; i++) {
            assertThat(status("/api/search/x", relaxed.key())).isEqualTo(200);
        }
    }

    @Test
    void invalidLimitsAreRejected() throws Exception {
        HttpResponse<String> response = send("PUT", "/admin/routes/search/limits", adminToken, null,
                "{\"key\":{\"algorithm\":\"SLIDING_WINDOW\",\"limit\":0,\"windowSeconds\":60}}");

        assertThat(response.statusCode()).isEqualTo(400);
    }

    @Test
    void revokedKeyStopsWorking() throws Exception {
        NewKey key = createKey("revoke-me", "user-revoke");
        assertThat(status("/api/search/x", key.key())).isEqualTo(200);

        HttpResponse<String> revoke = send("DELETE", "/admin/keys/" + key.id(), adminToken, null, null);

        assertThat(revoke.statusCode()).isEqualTo(204);
        assertThat(status("/api/search/x", key.key())).isEqualTo(401);
    }

    /** 300 simultaneous requests with one key against a limit of 10: exactly 10 may pass. */
    @Test
    void parallelRequestsNeverExceedTheLimit() throws Exception {
        NewKey key = createKey("parallel", "user-parallel");
        int hitsBefore = UPSTREAM_HITS.get();
        AtomicInteger ok = new AtomicInteger();
        AtomicInteger blocked = new AtomicInteger();

        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < 300; i++) {
                futures.add(pool.submit(() -> {
                    int code = status("/api/search/x", key.key());
                    if (code == 200) {
                        ok.incrementAndGet();
                    } else if (code == 429) {
                        blocked.incrementAndGet();
                    }
                    return null;
                }));
            }
            for (Future<?> future : futures) {
                future.get();
            }
        }

        assertThat(ok.get()).isEqualTo(10);
        assertThat(blocked.get()).isEqualTo(290);
        assertThat(UPSTREAM_HITS.get() - hitsBefore).isEqualTo(10);
    }

    // ---- admin API -----------------------------------------------------------------------------------------

    @Test
    void routesListShowsEffectiveLimits() throws Exception {
        HttpResponse<String> response = send("GET", "/admin/routes", adminToken, null, null);

        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode routes = json.readTree(response.body());
        List<String> ids = new ArrayList<>();
        routes.forEach(route -> ids.add(route.get("id").asText()));
        assertThat(ids).contains("orders", "search");
    }

    @Test
    void statsReportTrafficAndTopConsumers() throws Exception {
        NewKey key = createKey("stats-consumer", "user-stats");
        for (int i = 0; i < 12; i++) {
            status("/api/search/x", key.key());
        }

        // counters are flushed to Redis once a second
        JsonNode stats = null;
        boolean found = false;
        for (int attempt = 0; attempt < 20 && !found; attempt++) {
            Thread.sleep(500);
            stats = json.readTree(send("GET", "/admin/stats", adminToken, null, null).body());
            for (JsonNode consumer : stats.get("topConsumers")) {
                if (consumer.get("name").asText().equals("stats-consumer")
                        && consumer.get("requests").asLong() == 12
                        && consumer.get("blocked").asLong() == 2) {
                    found = true;
                }
            }
        }

        assertThat(found).as("consumer with 12 requests and 2 blocked in /admin/stats: %s", stats).isTrue();
        assertThat(stats.get("series").size()).isEqualTo(60);
        assertThat(stats.get("allowedLastMinute").asLong()).isGreaterThanOrEqualTo(10);
        assertThat(stats.get("blockedLastMinute").asLong()).isGreaterThanOrEqualTo(2);
    }

    @Test
    void prometheusEndpointExposesGatewayMetrics() throws Exception {
        NewKey key = createKey("metrics", "user-metrics");
        status("/api/search/x", key.key());

        HttpResponse<String> response = send("GET", "/actuator/prometheus", null, null, null);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("gatekeeper_requests_total");
    }
}
