package io.gatekeeper.limiter;

/**
 * The answer of one limiter check.
 *
 * @param allowed      whether the request may pass
 * @param limit        the configured limit, for response headers
 * @param remaining    requests (or whole tokens) left after this one
 * @param retryAfterMs when denied, how long until a retry can succeed; 0 when allowed
 */
public record Decision(boolean allowed, int limit, long remaining, long retryAfterMs) {
}
