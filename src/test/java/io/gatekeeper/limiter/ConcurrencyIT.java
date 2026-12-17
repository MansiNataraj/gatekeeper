package io.gatekeeper.limiter;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import io.gatekeeper.config.Algorithm;
import io.gatekeeper.config.LimitSpec;

/**
 * Hundreds of simultaneous requests, some arriving through a second "gateway instance" with its own Redis
 * connection. The limit must never be exceeded, because each decision is one atomic Lua script.
 */
class ConcurrencyIT {

    private static final int LIMIT = 100;
    private static final int ATTEMPTS = 600;

    /** Runs {@code attempts} checks at once (released together) and returns how many were allowed. */
    private static int hammer(int attempts, java.util.function.IntFunction<RateLimiter> limiterForAttempt,
                              String key, LimitSpec spec) throws Exception {
        AtomicInteger allowed = new AtomicInteger();
        CountDownLatch startGun = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < attempts; i++) {
                RateLimiter limiter = limiterForAttempt.apply(i);
                futures.add(pool.submit(() -> {
                    startGun.await();
                    if (limiter.check(key, spec).allowed()) {
                        allowed.incrementAndGet();
                    }
                    return null;
                }));
            }
            startGun.countDown();
            for (Future<?> future : futures) {
                future.get(30, TimeUnit.SECONDS);
            }
        }
        return allowed.get();
    }

    @Test
    void tokenBucketAdmitsExactlyCapacityUnderParallelLoad() throws Exception {
        TokenBucketLimiter limiter = new TokenBucketLimiter(new RedisScriptRunner(RedisSupport.newTemplate()));
        // refill is 100 per hour, so nothing meaningful refills while the test runs
        LimitSpec spec = new LimitSpec(Algorithm.TOKEN_BUCKET, LIMIT, 3600, null);

        int allowed = hammer(ATTEMPTS, i -> limiter, "test:conc:tb:" + UUID.randomUUID(), spec);

        assertThat(allowed).isEqualTo(LIMIT);
    }

    @Test
    void slidingWindowAdmitsExactlyTheLimitUnderParallelLoad() throws Exception {
        SlidingWindowLimiter limiter = new SlidingWindowLimiter(new RedisScriptRunner(RedisSupport.newTemplate()));
        LimitSpec spec = new LimitSpec(Algorithm.SLIDING_WINDOW, LIMIT, 60, null);

        int allowed = hammer(ATTEMPTS, i -> limiter, "test:conc:sw:" + UUID.randomUUID(), spec);

        assertThat(allowed).isEqualTo(LIMIT);
    }

    @Test
    void twoGatewayInstancesShareOneLimit() throws Exception {
        TokenBucketLimiter instanceA = new TokenBucketLimiter(new RedisScriptRunner(RedisSupport.newTemplate()));
        TokenBucketLimiter instanceB = new TokenBucketLimiter(new RedisScriptRunner(RedisSupport.newTemplate()));
        LimitSpec spec = new LimitSpec(Algorithm.TOKEN_BUCKET, LIMIT, 3600, null);

        int allowed = hammer(ATTEMPTS, i -> i % 2 == 0 ? instanceA : instanceB,
                "test:conc:two:" + UUID.randomUUID(), spec);

        assertThat(allowed).isEqualTo(LIMIT);
    }

    @Test
    void twoGatewayInstancesShareOneSlidingWindow() throws Exception {
        SlidingWindowLimiter instanceA = new SlidingWindowLimiter(new RedisScriptRunner(RedisSupport.newTemplate()));
        SlidingWindowLimiter instanceB = new SlidingWindowLimiter(new RedisScriptRunner(RedisSupport.newTemplate()));
        LimitSpec spec = new LimitSpec(Algorithm.SLIDING_WINDOW, LIMIT, 60, null);

        int allowed = hammer(ATTEMPTS, i -> i % 2 == 0 ? instanceA : instanceB,
                "test:conc:two-sw:" + UUID.randomUUID(), spec);

        assertThat(allowed).isEqualTo(LIMIT);
    }
}
