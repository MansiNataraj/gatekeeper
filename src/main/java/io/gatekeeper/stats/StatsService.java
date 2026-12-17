package io.gatekeeper.stats;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations;
import org.springframework.stereotype.Service;

import io.gatekeeper.keys.ApiKeyInfo;
import io.gatekeeper.keys.ApiKeyService;

/** Reads the dashboard numbers back out of Redis. */
@Service
public class StatsService {

    private static final int WINDOW_SECONDS = 60;
    private static final int TOP_N = 10;

    public record Point(long second, long allowed, long blocked) {
    }

    public record Consumer(String keyId, String name, String userId, long requests, long blocked) {
    }

    public record Snapshot(List<Point> series, long allowedLastMinute, long blockedLastMinute, List<Consumer> topConsumers) {
    }

    private final StringRedisTemplate redis;
    private final ApiKeyService keys;

    public StatsService(StringRedisTemplate redis, ApiKeyService keys) {
        this.redis = redis;
        this.keys = keys;
    }

    public Snapshot snapshot() {
        long nowSecond = System.currentTimeMillis() / 1000;
        long firstSecond = nowSecond - WINDOW_SECONDS + 1;

        List<String> allowedKeys = new ArrayList<>();
        List<String> blockedKeys = new ArrayList<>();
        for (long s = firstSecond; s <= nowSecond; s++) {
            allowedKeys.add(StatsRecorder.ALLOWED_PREFIX + s);
            blockedKeys.add(StatsRecorder.BLOCKED_PREFIX + s);
        }
        List<String> allowedValues = redis.opsForValue().multiGet(allowedKeys);
        List<String> blockedValues = redis.opsForValue().multiGet(blockedKeys);

        List<Point> series = new ArrayList<>();
        long allowedTotal = 0;
        long blockedTotal = 0;
        for (int i = 0; i < WINDOW_SECONDS; i++) {
            long a = parse(allowedValues, i);
            long b = parse(blockedValues, i);
            allowedTotal += a;
            blockedTotal += b;
            series.add(new Point(firstSecond + i, a, b));
        }

        return new Snapshot(series, allowedTotal, blockedTotal, topConsumers());
    }

    private List<Consumer> topConsumers() {
        Set<ZSetOperations.TypedTuple<String>> top =
                redis.opsForZSet().reverseRangeWithScores(StatsRecorder.TOP_REQUESTS, 0, TOP_N - 1);
        List<Consumer> consumers = new ArrayList<>();
        if (top == null) {
            return consumers;
        }
        Map<String, Long> blocked = new HashMap<>();
        for (ZSetOperations.TypedTuple<String> tuple : top) {
            Double blockedScore = redis.opsForZSet().score(StatsRecorder.TOP_BLOCKED, tuple.getValue());
            blocked.put(tuple.getValue(), blockedScore == null ? 0L : blockedScore.longValue());
        }
        for (ZSetOperations.TypedTuple<String> tuple : top) {
            String keyId = tuple.getValue();
            Optional<ApiKeyInfo> info = keys.findById(keyId);
            double score = tuple.getScore() == null ? 0 : tuple.getScore();
            consumers.add(new Consumer(
                    keyId,
                    info.map(ApiKeyInfo::name).orElse("(deleted)"),
                    info.map(ApiKeyInfo::userId).orElse("-"),
                    (long) score,
                    blocked.getOrDefault(keyId, 0L)));
        }
        return consumers;
    }

    private static long parse(List<String> values, int index) {
        if (values == null || index >= values.size() || values.get(index) == null) {
            return 0;
        }
        return Long.parseLong(values.get(index));
    }
}
