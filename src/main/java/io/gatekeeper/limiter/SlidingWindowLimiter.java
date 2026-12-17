package io.gatekeeper.limiter;

import java.util.UUID;

import org.springframework.stereotype.Component;

import io.gatekeeper.config.Algorithm;
import io.gatekeeper.config.LimitSpec;

/**
 * Sliding window log: at most {@code limit} requests in any {@code windowSeconds} span, with no
 * boundary effect. Costs one sorted-set entry per request inside the window.
 */
@Component
public class SlidingWindowLimiter implements RateLimiter {

    private final ScriptRunner scripts;

    public SlidingWindowLimiter(ScriptRunner scripts) {
        this.scripts = scripts;
    }

    @Override
    public Algorithm algorithm() {
        return Algorithm.SLIDING_WINDOW;
    }

    @Override
    public Decision check(String key, LimitSpec spec) {
        long[] result = scripts.run(ScriptRunner.SLIDING_WINDOW, key,
                Integer.toString(spec.getLimit()),
                Long.toString(spec.getWindowSeconds() * 1000L),
                UUID.randomUUID().toString());
        return new Decision(result[0] == 1, spec.getLimit(), result[1], result[2]);
    }
}
