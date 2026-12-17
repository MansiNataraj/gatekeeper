package io.gatekeeper.config;

/**
 * One rate limit: at most {@code limit} requests per {@code windowSeconds}.
 *
 * <p>For {@link Algorithm#SLIDING_WINDOW} that is exactly the rule. For {@link Algorithm#TOKEN_BUCKET}
 * the bucket refills at {@code limit / windowSeconds} tokens per second and holds up to {@code burst}
 * tokens (defaults to {@code limit}).
 */
public class LimitSpec {

    private Algorithm algorithm = Algorithm.TOKEN_BUCKET;
    private int limit = 100;
    private int windowSeconds = 60;
    private Integer burst;

    public LimitSpec() {
    }

    public LimitSpec(Algorithm algorithm, int limit, int windowSeconds, Integer burst) {
        this.algorithm = algorithm;
        this.limit = limit;
        this.windowSeconds = windowSeconds;
        this.burst = burst;
    }

    public Algorithm getAlgorithm() {
        return algorithm;
    }

    public void setAlgorithm(Algorithm algorithm) {
        this.algorithm = algorithm;
    }

    public int getLimit() {
        return limit;
    }

    public void setLimit(int limit) {
        this.limit = limit;
    }

    public int getWindowSeconds() {
        return windowSeconds;
    }

    public void setWindowSeconds(int windowSeconds) {
        this.windowSeconds = windowSeconds;
    }

    public Integer getBurst() {
        return burst;
    }

    public void setBurst(Integer burst) {
        this.burst = burst;
    }

    /** Bucket capacity for the token bucket: the burst if set, otherwise the limit. */
    public int effectiveBurst() {
        return burst != null ? burst : limit;
    }

    /** Throws {@link IllegalArgumentException} if the spec cannot be enforced. */
    public void validate() {
        if (algorithm == null) {
            throw new IllegalArgumentException("algorithm is required");
        }
        if (limit < 1) {
            throw new IllegalArgumentException("limit must be at least 1");
        }
        if (windowSeconds < 1) {
            throw new IllegalArgumentException("windowSeconds must be at least 1");
        }
        if (burst != null && burst < 1) {
            throw new IllegalArgumentException("burst must be at least 1");
        }
    }
}
