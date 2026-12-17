package io.gatekeeper.limiter;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

import org.junit.jupiter.api.Test;

import io.gatekeeper.config.Algorithm;
import io.gatekeeper.config.FailureMode;
import io.gatekeeper.config.GatekeeperProperties;
import io.gatekeeper.config.LimitSpec;
import io.gatekeeper.config.RouteConfig;
import io.gatekeeper.limiter.RateLimitService.Status;
import io.gatekeeper.routes.EffectiveLimits;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

class RateLimitServiceTest {

    /** A limiter whose answer the test decides, and which remembers every key it was asked about. */
    private static class StubLimiter implements RateLimiter {
        final Algorithm algorithm;
        final Function<String, Decision> answer;
        final List<String> keys = new ArrayList<>();

        StubLimiter(Algorithm algorithm, Function<String, Decision> answer) {
            this.algorithm = algorithm;
            this.answer = answer;
        }

        @Override
        public Algorithm algorithm() {
            return algorithm;
        }

        @Override
        public Decision check(String key, LimitSpec spec) {
            keys.add(key);
            return answer.apply(key);
        }
    }

    private static final LimitSpec TOKEN = new LimitSpec(Algorithm.TOKEN_BUCKET, 10, 10, null);
    private static final LimitSpec WINDOW = new LimitSpec(Algorithm.SLIDING_WINDOW, 5, 10, null);

    private final GatekeeperProperties properties = new GatekeeperProperties();
    private final RouteConfig route = route(null);

    private RouteConfig route(FailureMode mode) {
        RouteConfig route = new RouteConfig();
        route.setId("orders");
        route.setFailureMode(mode);
        return route;
    }

    private RateLimitService service(StubLimiter token, StubLimiter window) {
        return new RateLimitService(List.of(token, window), properties, new SimpleMeterRegistry());
    }

    private static Decision allow(long remaining) {
        return new Decision(true, 10, remaining, 0);
    }

    private static Decision deny() {
        return new Decision(false, 10, 0, 1200);
    }

    @Test
    void allowedWhenEveryLimitPasses() {
        StubLimiter token = new StubLimiter(Algorithm.TOKEN_BUCKET, k -> allow(9));
        StubLimiter window = new StubLimiter(Algorithm.SLIDING_WINDOW, k -> allow(4));

        RateLimitService.Result result = service(token, window)
                .check(route, "key1", "user1", new EffectiveLimits(TOKEN, WINDOW));

        assertThat(result.status()).isEqualTo(Status.ALLOWED);
        assertThat(result.decision().remaining()).isEqualTo(4);
        assertThat(result.scope()).isEqualTo("user");
    }

    @Test
    void keyAndUserUseSeparateRedisKeys() {
        StubLimiter token = new StubLimiter(Algorithm.TOKEN_BUCKET, k -> allow(9));
        StubLimiter window = new StubLimiter(Algorithm.SLIDING_WINDOW, k -> allow(4));

        service(token, window).check(route, "key1", "user1", new EffectiveLimits(TOKEN, WINDOW));

        assertThat(token.keys).containsExactly("gk:rl:orders:key:key1");
        assertThat(window.keys).containsExactly("gk:rl:orders:user:user1");
    }

    @Test
    void keyLimitDeniesAndUserLimitIsNotConsulted() {
        StubLimiter token = new StubLimiter(Algorithm.TOKEN_BUCKET, k -> deny());
        StubLimiter window = new StubLimiter(Algorithm.SLIDING_WINDOW, k -> allow(4));

        RateLimitService.Result result = service(token, window)
                .check(route, "key1", "user1", new EffectiveLimits(TOKEN, WINDOW));

        assertThat(result.status()).isEqualTo(Status.DENIED);
        assertThat(result.scope()).isEqualTo("key");
        assertThat(window.keys).isEmpty();
    }

    @Test
    void userLimitCanDenyWhenKeyLimitPasses() {
        StubLimiter token = new StubLimiter(Algorithm.TOKEN_BUCKET, k -> allow(9));
        StubLimiter window = new StubLimiter(Algorithm.SLIDING_WINDOW, k -> deny());

        RateLimitService.Result result = service(token, window)
                .check(route, "key1", "user1", new EffectiveLimits(TOKEN, WINDOW));

        assertThat(result.status()).isEqualTo(Status.DENIED);
        assertThat(result.scope()).isEqualTo("user");
        assertThat(result.decision().retryAfterMs()).isEqualTo(1200);
    }

    @Test
    void routeWithoutLimitsAllowsEverythingWithoutTouchingRedis() {
        StubLimiter token = new StubLimiter(Algorithm.TOKEN_BUCKET, k -> deny());
        StubLimiter window = new StubLimiter(Algorithm.SLIDING_WINDOW, k -> deny());

        RateLimitService.Result result = service(token, window)
                .check(route, "key1", "user1", new EffectiveLimits(null, null));

        assertThat(result.status()).isEqualTo(Status.ALLOWED);
        assertThat(token.keys).isEmpty();
        assertThat(window.keys).isEmpty();
    }

    @Test
    void redisFailureFailsOpenByDefault() {
        StubLimiter token = new StubLimiter(Algorithm.TOKEN_BUCKET, k -> {
            throw new IllegalStateException("redis down");
        });
        StubLimiter window = new StubLimiter(Algorithm.SLIDING_WINDOW, k -> allow(1));

        RateLimitService.Result result = service(token, window)
                .check(route, "key1", "user1", new EffectiveLimits(TOKEN, WINDOW));

        assertThat(result.status()).isEqualTo(Status.DEGRADED);
    }

    @Test
    void redisFailureFailsClosedWhenConfiguredGlobally() {
        properties.setRedisFailureMode(FailureMode.FAIL_CLOSED);
        StubLimiter token = new StubLimiter(Algorithm.TOKEN_BUCKET, k -> {
            throw new IllegalStateException("redis down");
        });
        StubLimiter window = new StubLimiter(Algorithm.SLIDING_WINDOW, k -> allow(1));

        RateLimitService.Result result = service(token, window)
                .check(route, "key1", "user1", new EffectiveLimits(TOKEN, null));

        assertThat(result.status()).isEqualTo(Status.UNAVAILABLE);
    }

    @Test
    void routeFailureModeOverridesTheGlobalOne() {
        properties.setRedisFailureMode(FailureMode.FAIL_OPEN);
        StubLimiter token = new StubLimiter(Algorithm.TOKEN_BUCKET, k -> {
            throw new IllegalStateException("redis down");
        });
        StubLimiter window = new StubLimiter(Algorithm.SLIDING_WINDOW, k -> allow(1));

        RateLimitService.Result closed = service(token, window)
                .check(route(FailureMode.FAIL_CLOSED), "key1", "user1", new EffectiveLimits(TOKEN, null));

        assertThat(closed.status()).isEqualTo(Status.UNAVAILABLE);
    }
}
