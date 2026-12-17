package io.gatekeeper.limiter;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;

import io.gatekeeper.config.Algorithm;
import io.gatekeeper.config.LimitSpec;

/** The token bucket Lua script against a real Redis. */
class TokenBucketLimiterIT {

    private final StringRedisTemplate redis = RedisSupport.newTemplate();
    private final TokenBucketLimiter limiter = new TokenBucketLimiter(new RedisScriptRunner(redis));

    private static String key() {
        return "test:tb:" + UUID.randomUUID();
    }

    @Test
    void allowsExactlyCapacityRequestsThenDenies() {
        String key = key();
        // 5 per 100s: bucket of 5, refilling one token every 20 seconds
        LimitSpec spec = new LimitSpec(Algorithm.TOKEN_BUCKET, 5, 100, null);

        for (int expectedRemaining = 4; expectedRemaining >= 0; expectedRemaining--) {
            Decision decision = limiter.check(key, spec);
            assertThat(decision.allowed()).isTrue();
            assertThat(decision.remaining()).isEqualTo(expectedRemaining);
        }

        Decision denied = limiter.check(key, spec);
        assertThat(denied.allowed()).isFalse();
        assertThat(denied.retryAfterMs()).isBetween(1L, 20_000L);
    }

    @Test
    void burstCanBeLargerThanTheSustainedRate() {
        String key = key();
        LimitSpec spec = new LimitSpec(Algorithm.TOKEN_BUCKET, 1, 100, 5);

        for (int i = 0; i < 5; i++) {
            assertThat(limiter.check(key, spec).allowed()).isTrue();
        }
        assertThat(limiter.check(key, spec).allowed()).isFalse();
    }

    @Test
    void tokensRefillOverTime() throws InterruptedException {
        String key = key();
        // 10 per second
        LimitSpec spec = new LimitSpec(Algorithm.TOKEN_BUCKET, 10, 1, null);
        for (int i = 0; i < 10; i++) {
            limiter.check(key, spec);
        }
        assertThat(limiter.check(key, spec).allowed()).isFalse();

        Thread.sleep(500);

        int allowed = 0;
        for (int i = 0; i < 20; i++) {
            if (limiter.check(key, spec).allowed()) {
                allowed++;
            }
        }
        // about 5 tokens came back in half a second; allow generous slack for scheduling jitter
        assertThat(allowed).isBetween(3, 8);
    }

    @Test
    void bucketNeverRefillsAboveCapacity() throws InterruptedException {
        String key = key();
        LimitSpec spec = new LimitSpec(Algorithm.TOKEN_BUCKET, 3, 1, null);
        limiter.check(key, spec);

        Thread.sleep(1500);

        int allowed = 0;
        for (int i = 0; i < 10; i++) {
            if (limiter.check(key, spec).allowed()) {
                allowed++;
            }
        }
        assertThat(allowed).isBetween(3, 4);
    }

    @Test
    void keysAreIndependent() {
        LimitSpec spec = new LimitSpec(Algorithm.TOKEN_BUCKET, 1, 100, null);
        String a = key();
        String b = key();

        assertThat(limiter.check(a, spec).allowed()).isTrue();
        assertThat(limiter.check(a, spec).allowed()).isFalse();
        assertThat(limiter.check(b, spec).allowed()).isTrue();
    }

    @Test
    void stateExpiresSoIdleKeysDoNotPileUp() {
        String key = key();
        limiter.check(key, new LimitSpec(Algorithm.TOKEN_BUCKET, 10, 10, null));

        Long ttlMs = redis.getExpire(key, TimeUnit.MILLISECONDS);

        assertThat(ttlMs).isNotNull().isPositive().isLessThanOrEqualTo(12_000L);
    }
}
