package io.gatekeeper.keys;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import io.gatekeeper.config.GatekeeperProperties;

/**
 * Creates, revokes and authenticates API keys. Keys live in Redis so every gateway instance sees them.
 *
 * <p>Validated keys are cached in memory for a few seconds so the hot path does not need an extra
 * Redis round trip, and so a Redis outage does not immediately lock out keys that were just used.
 * Consequence: a revoked key keeps working on other instances for up to {@code key-cache-ttl-ms}.
 */
@Service
public class ApiKeyService {

    /** Cached keys are still used during a Redis outage for this long. */
    private static final long STALE_IF_ERROR_MS = 10 * 60 * 1000L;

    private static final SecureRandom RANDOM = new SecureRandom();

    private record CacheEntry(ApiKeyInfo info, long loadedAtMs) {
    }

    private final StringRedisTemplate redis;
    private final GatekeeperProperties properties;
    private final Map<String, CacheEntry> cache = new ConcurrentHashMap<>();

    public ApiKeyService(StringRedisTemplate redis, GatekeeperProperties properties) {
        this.redis = redis;
        this.properties = properties;
    }

    public CreatedApiKey create(String name, String userId) {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("name is required");
        }
        if (userId == null || userId.isBlank()) {
            throw new IllegalArgumentException("userId is required");
        }
        String id = UUID.randomUUID().toString().substring(0, 8);
        byte[] random = new byte[32];
        RANDOM.nextBytes(random);
        String rawKey = "gk_" + Base64.getUrlEncoder().withoutPadding().encodeToString(random);
        String hash = sha256(rawKey);
        long now = System.currentTimeMillis();

        Map<String, String> fields = new HashMap<>();
        fields.put("id", id);
        fields.put("name", name.trim());
        fields.put("userId", userId.trim());
        fields.put("createdAt", Long.toString(now));
        fields.put("revoked", "false");
        redis.opsForHash().putAll(keyOf(id), fields);
        redis.opsForValue().set(hashKey(hash), id);
        redis.opsForSet().add("gk:keys", id);

        return new CreatedApiKey(new ApiKeyInfo(id, name.trim(), userId.trim(), now, false), rawKey);
    }

    public List<ApiKeyInfo> list() {
        Set<String> ids = redis.opsForSet().members("gk:keys");
        List<ApiKeyInfo> keys = new ArrayList<>();
        if (ids != null) {
            for (String id : ids) {
                findById(id).ifPresent(keys::add);
            }
        }
        keys.sort(Comparator.comparingLong(ApiKeyInfo::createdAtMs));
        return keys;
    }

    public Optional<ApiKeyInfo> findById(String id) {
        Map<Object, Object> fields = redis.opsForHash().entries(keyOf(id));
        if (fields.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(toInfo(fields));
    }

    /** Marks a key revoked. @return false if no such key exists. */
    public boolean revoke(String id) {
        if (findById(id).isEmpty()) {
            return false;
        }
        redis.opsForHash().put(keyOf(id), "revoked", "true");
        cache.values().removeIf(entry -> entry.info().id().equals(id));
        return true;
    }

    /**
     * Looks up the key behind a raw API key.
     *
     * @return the key if it exists and is not revoked, otherwise empty
     * @throws RuntimeException if Redis is unreachable and the key is not in the local cache
     */
    public Optional<ApiKeyInfo> authenticate(String rawKey) {
        String hash = sha256(rawKey);
        long now = System.currentTimeMillis();
        CacheEntry cached = cache.get(hash);
        if (cached != null && now - cached.loadedAtMs() < properties.getKeyCacheTtlMs()) {
            return Optional.of(cached.info());
        }
        try {
            String id = redis.opsForValue().get(hashKey(hash));
            Optional<ApiKeyInfo> info = id == null ? Optional.empty() : findById(id);
            if (info.isPresent() && !info.get().revoked()) {
                cache.put(hash, new CacheEntry(info.get(), now));
                return info;
            }
            cache.remove(hash);
            return Optional.empty();
        } catch (RuntimeException e) {
            if (cached != null && now - cached.loadedAtMs() < STALE_IF_ERROR_MS) {
                return Optional.of(cached.info());
            }
            throw e;
        }
    }

    private static ApiKeyInfo toInfo(Map<Object, Object> fields) {
        return new ApiKeyInfo(
                String.valueOf(fields.get("id")),
                String.valueOf(fields.get("name")),
                String.valueOf(fields.get("userId")),
                Long.parseLong(String.valueOf(fields.get("createdAt"))),
                Boolean.parseBoolean(String.valueOf(fields.get("revoked"))));
    }

    private static String keyOf(String id) {
        return "gk:key:" + id;
    }

    private static String hashKey(String hash) {
        return "gk:keyhash:" + hash;
    }

    static String sha256(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
