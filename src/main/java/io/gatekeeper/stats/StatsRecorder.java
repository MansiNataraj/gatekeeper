package io.gatekeeper.stats;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Counts requests in memory on the hot path and flushes them to Redis once a second, so the
 * dashboard sees traffic from every gateway instance without adding Redis calls per request.
 * If Redis is down at flush time those counts are dropped; the Prometheus metrics are unaffected.
 */
@Component
public class StatsRecorder {

    static final String ALLOWED_PREFIX = "gk:stats:allowed:";
    static final String BLOCKED_PREFIX = "gk:stats:blocked:";
    static final String TOP_REQUESTS = "gk:stats:top:requests";
    static final String TOP_BLOCKED = "gk:stats:top:blocked";
    private static final long SECOND_KEY_TTL_SECONDS = 300;

    private static final Logger log = LoggerFactory.getLogger(StatsRecorder.class);

    private final StringRedisTemplate redis;
    private final LongAdder allowed = new LongAdder();
    private final LongAdder blocked = new LongAdder();
    private final Map<String, LongAdder> requestsByConsumer = new ConcurrentHashMap<>();
    private final Map<String, LongAdder> blockedByConsumer = new ConcurrentHashMap<>();

    public StatsRecorder(StringRedisTemplate redis) {
        this.redis = redis;
    }

    /** Records one request decided by the limiter. {@code consumerId} is the API key id. */
    public void record(String consumerId, boolean wasBlocked) {
        requestsByConsumer.computeIfAbsent(consumerId, k -> new LongAdder()).increment();
        if (wasBlocked) {
            blocked.increment();
            blockedByConsumer.computeIfAbsent(consumerId, k -> new LongAdder()).increment();
        } else {
            allowed.increment();
        }
    }

    @Scheduled(fixedRate = 1000)
    public void flush() {
        long allowedCount = allowed.sumThenReset();
        long blockedCount = blocked.sumThenReset();
        try {
            long second = System.currentTimeMillis() / 1000;
            if (allowedCount > 0) {
                redis.opsForValue().increment(ALLOWED_PREFIX + second, allowedCount);
                redis.expire(ALLOWED_PREFIX + second, java.time.Duration.ofSeconds(SECOND_KEY_TTL_SECONDS));
            }
            if (blockedCount > 0) {
                redis.opsForValue().increment(BLOCKED_PREFIX + second, blockedCount);
                redis.expire(BLOCKED_PREFIX + second, java.time.Duration.ofSeconds(SECOND_KEY_TTL_SECONDS));
            }
            flushConsumers(requestsByConsumer, TOP_REQUESTS);
            flushConsumers(blockedByConsumer, TOP_BLOCKED);
        } catch (RuntimeException e) {
            log.debug("Could not flush stats to Redis: {}", e.toString());
        }
    }

    private void flushConsumers(Map<String, LongAdder> counters, String zsetKey) {
        for (Map.Entry<String, LongAdder> entry : counters.entrySet()) {
            long count = entry.getValue().sumThenReset();
            if (count > 0) {
                redis.opsForZSet().incrementScore(zsetKey, entry.getKey(), count);
            }
        }
    }
}
