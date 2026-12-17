package io.gatekeeper.limiter;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashSet;

import org.junit.jupiter.api.Test;

import io.gatekeeper.config.Algorithm;
import io.gatekeeper.config.LimitSpec;

class SlidingWindowLimiterTest {

    private final FakeScriptRunner runner = new FakeScriptRunner();
    private final SlidingWindowLimiter limiter = new SlidingWindowLimiter(runner);

    @Test
    void reportsItsAlgorithm() {
        assertThat(limiter.algorithm()).isEqualTo(Algorithm.SLIDING_WINDOW);
    }

    @Test
    void sendsLimitAndWindowInMilliseconds() {
        limiter.check("some-key", new LimitSpec(Algorithm.SLIDING_WINDOW, 10, 30, null));

        assertThat(runner.lastScript).isEqualTo(ScriptRunner.SLIDING_WINDOW);
        assertThat(runner.lastKey).isEqualTo("some-key");
        assertThat(runner.lastArgs.get(0)).isEqualTo("10");
        assertThat(runner.lastArgs.get(1)).isEqualTo("30000");
    }

    @Test
    void everyRequestGetsAUniqueMember() {
        HashSet<String> members = new HashSet<>();
        for (int i = 0; i < 50; i++) {
            limiter.check("k", new LimitSpec(Algorithm.SLIDING_WINDOW, 10, 30, null));
            members.add(runner.lastArgs.get(2));
        }

        assertThat(members).hasSize(50);
    }

    @Test
    void resultIsParsed() {
        runner.result = new long[] {0, 0, 2300};

        Decision decision = limiter.check("k", new LimitSpec(Algorithm.SLIDING_WINDOW, 10, 30, null));

        assertThat(decision.allowed()).isFalse();
        assertThat(decision.retryAfterMs()).isEqualTo(2300);
        assertThat(decision.limit()).isEqualTo(10);
    }
}
