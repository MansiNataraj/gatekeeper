package io.gatekeeper.limiter;

import io.gatekeeper.config.Algorithm;
import io.gatekeeper.config.LimitSpec;

public interface RateLimiter {

    Algorithm algorithm();

    /** Counts one request against {@code key} and says whether it may pass. */
    Decision check(String key, LimitSpec spec);
}
