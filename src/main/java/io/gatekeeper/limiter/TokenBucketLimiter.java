package io.gatekeeper.limiter;

import java.util.Locale;

import org.springframework.stereotype.Component;

import io.gatekeeper.config.Algorithm;
import io.gatekeeper.config.LimitSpec;

/**
 * Token bucket: the bucket holds up to {@code burst} tokens and refills at {@code limit / windowSeconds}
 * per second. Each request takes one token. Allows short bursts, then settles to the refill rate.
 */
@Component
public class TokenBucketLimiter implements RateLimiter {

    private final ScriptRunner scripts;

    public TokenBucketLimiter(ScriptRunner scripts) {
        this.scripts = scripts;
    }

    @Override
    public Algorithm algorithm() {
        return Algorithm.TOKEN_BUCKET;
    }

    @Override
    public Decision check(String key, LimitSpec spec) {
        double refillPerSecond = spec.getLimit() / (double) spec.getWindowSeconds();
        long[] result = scripts.run(ScriptRunner.TOKEN_BUCKET, key,
                Integer.toString(spec.effectiveBurst()),
                String.format(Locale.ROOT, "%.9f", refillPerSecond),
                "1");
        return new Decision(result[0] == 1, spec.getLimit(), result[1], result[2]);
    }
}
