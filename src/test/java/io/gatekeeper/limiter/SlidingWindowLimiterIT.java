package io.gatekeeper.limiter;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;

import io.gatekeeper.config.Algorithm;
import io.gatekeeper.config.LimitSpec;

/** The sliding window Lua script against a real Redis. */
class SlidingWindowLimiterIT {

    private final StringRedisTemplate redis = RedisSupport.newTemplate();
    private final SlidingWindowLimiter limiter = new SlidingWindowLimiter(new RedisScriptRunner(redis));

    private static String key() {
        return "test:sw:" + UUID.randomUUID();
    }

    @Test
    void allowsLimitRequestsThenDeniesWithRetryAfter() {
        String key = key();
        LimitSpec spec = new LimitSpec(Algorithm.SLIDING_WINDOW, 3, 1, null);

        for (int expectedRemaining = 2; expectedRemaining >= 0; expectedRemaining--) {
            Decision decision = limiter.check(key, spec);
            assertThat(decision.allowed()).isTrue();
            assertThat(decision.remaining()).isEqualTo(expectedRemaining);
        }

        Decision denied = limiter.check(key, spec);
        assertThat(denied.allowed()).isFalse();
        assertThat(denied.retryAfterMs()).isBetween(1L, 1000L);
    }

    @Test
    void allowsAgainOnceTheWindowHasPassed() throws InterruptedException {
        String key = key();
        LimitSpec spec = new LimitSpec(Algorithm.SLIDING_WINDOW, 2, 1, null);
        limiter.check(key, spec);
        limiter.check(key, spec);
        assertThat(limiter.check(key, spec).allowed()).isFalse();

        Thread.sleep(1100);

        assertThat(limiter.check(key, spec).allowed()).isTrue();
    }

    @Test
    void doesNotAllowADoubleBurstAcrossAWindowBoundary() throws InterruptedException {
        String key = key();
        // 5 per 2 seconds. A fixed window would let 5 through just before the boundary and 5 just after.
        LimitSpec spec = new LimitSpec(Algorithm.SLIDING_WINDOW, 5, 2, null);
        for (int i = 0; i < 5; i++) {
            assertThat(limiter.check(key, spec).allowed()).isTrue();
        }

        Thread.sleep(1200);
        assertThat(limiter.check(key, spec).allowed()).isFalse();

        Thread.sleep(1000);
        assertThat(limiter.check(key, spec).allowed()).isTrue();
    }

    @Test
    void deniedRequestsDoNotUseUpSlots() throws InterruptedException {
        String key = key();
        LimitSpec spec = new LimitSpec(Algorithm.SLIDING_WINDOW, 2, 1, null);
        limiter.check(key, spec);
        limiter.check(key, spec);
        for (int i = 0; i < 10; i++) {
            assertThat(limiter.check(key, spec).allowed()).isFalse();
        }

        Thread.sleep(1100);

        assertThat(limiter.check(key, spec).allowed()).isTrue();
        assertThat(limiter.check(key, spec).allowed()).isTrue();
        assertThat(limiter.check(key, spec).allowed()).isFalse();
    }

    @Test
    void keysAreIndependent() {
        LimitSpec spec = new LimitSpec(Algorithm.SLIDING_WINDOW, 1, 60, null);
        String a = key();
        String b = key();

        assertThat(limiter.check(a, spec).allowed()).isTrue();
        assertThat(limiter.check(a, spec).allowed()).isFalse();
        assertThat(limiter.check(b, spec).allowed()).isTrue();
    }
}
