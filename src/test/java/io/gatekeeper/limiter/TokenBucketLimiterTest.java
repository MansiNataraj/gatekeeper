package io.gatekeeper.limiter;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import io.gatekeeper.config.Algorithm;
import io.gatekeeper.config.LimitSpec;

class TokenBucketLimiterTest {

    private final FakeScriptRunner runner = new FakeScriptRunner();
    private final TokenBucketLimiter limiter = new TokenBucketLimiter(runner);

    @Test
    void reportsItsAlgorithm() {
        assertThat(limiter.algorithm()).isEqualTo(Algorithm.TOKEN_BUCKET);
    }

    @Test
    void sendsCapacityRefillRateAndOneRequestedToken() {
        // 100 requests per 50 seconds = 2 tokens per second, bucket holds 30
        LimitSpec spec = new LimitSpec(Algorithm.TOKEN_BUCKET, 100, 50, 30);

        limiter.check("some-key", spec);

        assertThat(runner.lastScript).isEqualTo(ScriptRunner.TOKEN_BUCKET);
        assertThat(runner.lastKey).isEqualTo("some-key");
        assertThat(runner.lastArgs).containsExactly("30", "2.000000000", "1");
    }

    @Test
    void burstDefaultsToTheLimit() {
        limiter.check("k", new LimitSpec(Algorithm.TOKEN_BUCKET, 20, 10, null));

        assertThat(runner.lastArgs.get(0)).isEqualTo("20");
    }

    @Test
    void refillRateCanBeFractional() {
        limiter.check("k", new LimitSpec(Algorithm.TOKEN_BUCKET, 1, 4, null));

        assertThat(runner.lastArgs.get(1)).isEqualTo("0.250000000");
    }

    @Test
    void allowedResultIsParsed() {
        runner.result = new long[] {1, 7, 0};

        Decision decision = limiter.check("k", new LimitSpec(Algorithm.TOKEN_BUCKET, 10, 10, null));

        assertThat(decision.allowed()).isTrue();
        assertThat(decision.remaining()).isEqualTo(7);
        assertThat(decision.limit()).isEqualTo(10);
        assertThat(decision.retryAfterMs()).isZero();
    }

    @Test
    void deniedResultCarriesRetryAfter() {
        runner.result = new long[] {0, 0, 1500};

        Decision decision = limiter.check("k", new LimitSpec(Algorithm.TOKEN_BUCKET, 10, 10, null));

        assertThat(decision.allowed()).isFalse();
        assertThat(decision.retryAfterMs()).isEqualTo(1500);
    }

    @Test
    void storeFailuresPropagateToTheCaller() {
        runner.failure = new IllegalStateException("redis down");

        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,
                () -> limiter.check("k", new LimitSpec(Algorithm.TOKEN_BUCKET, 10, 10, null)));
    }
}
