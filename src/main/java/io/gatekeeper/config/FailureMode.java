package io.gatekeeper.config;

/** What the gateway does with a request when Redis (the shared limiter state) is unreachable. */
public enum FailureMode {
    /** Let the request through, unlimited, and flag it as degraded. */
    FAIL_OPEN,
    /** Reject the request with 503. */
    FAIL_CLOSED
}
