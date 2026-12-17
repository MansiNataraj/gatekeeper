package io.gatekeeper.routes;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.gatekeeper.config.GatekeeperProperties;
import io.gatekeeper.config.LimitSpec;
import io.gatekeeper.config.RouteConfig;

/**
 * Knows the configured routes and which limits apply to each right now. Limits can be replaced at
 * runtime through the admin API; the replacement lives in Redis so all instances share it.
 */
@Component
public class RouteRegistry {

    private static final Logger log = LoggerFactory.getLogger(RouteRegistry.class);

    /** A runtime replacement for a route's configured limits. A null field keeps the configured value. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record LimitsOverride(LimitSpec key, LimitSpec user) {
    }

    private record CachedOverride(LimitsOverride override, long loadedAtMs) {
    }

    private final List<RouteConfig> routes;
    private final StringRedisTemplate redis;
    private final GatekeeperProperties properties;
    private final ObjectMapper mapper = new ObjectMapper();
    private final Map<String, CachedOverride> cache = new ConcurrentHashMap<>();

    public RouteRegistry(GatekeeperProperties properties, StringRedisTemplate redis) {
        this.properties = properties;
        this.redis = redis;
        this.routes = properties.getRoutes().stream()
                .sorted(Comparator.comparingInt((RouteConfig r) -> r.getPathPrefix().length()).reversed())
                .toList();
    }

    public List<RouteConfig> all() {
        return properties.getRoutes();
    }

    public Optional<RouteConfig> byId(String id) {
        return routes.stream().filter(r -> r.getId().equals(id)).findFirst();
    }

    /** Longest matching path prefix wins. A prefix matches whole path segments only. */
    public Optional<RouteConfig> match(String path) {
        for (RouteConfig route : routes) {
            String prefix = route.getPathPrefix();
            if (path.equals(prefix) || path.startsWith(prefix.endsWith("/") ? prefix : prefix + "/")) {
                return Optional.of(route);
            }
        }
        return Optional.empty();
    }

    public EffectiveLimits effectiveLimits(RouteConfig route) {
        LimitsOverride override = loadOverride(route.getId());
        LimitSpec key = override != null && override.key() != null ? override.key() : route.getKeyLimit();
        LimitSpec user = override != null && override.user() != null ? override.user() : route.getUserLimit();
        return new EffectiveLimits(key, user);
    }

    public LimitsOverride currentOverride(String routeId) {
        return loadOverride(routeId);
    }

    public void setOverride(String routeId, LimitsOverride override) {
        try {
            redis.opsForValue().set(overrideKey(routeId), mapper.writeValueAsString(override));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
        cache.remove(routeId);
    }

    public void clearOverride(String routeId) {
        redis.delete(overrideKey(routeId));
        cache.remove(routeId);
    }

    private LimitsOverride loadOverride(String routeId) {
        long now = System.currentTimeMillis();
        CachedOverride cached = cache.get(routeId);
        if (cached != null && now - cached.loadedAtMs() < properties.getLimitsCacheTtlMs()) {
            return cached.override();
        }
        try {
            String json = redis.opsForValue().get(overrideKey(routeId));
            LimitsOverride override = json == null ? null : mapper.readValue(json, LimitsOverride.class);
            cache.put(routeId, new CachedOverride(override, now));
            return override;
        } catch (RuntimeException | JsonProcessingException e) {
            // Redis down or unreadable value: keep using the last known override, else the configured limits.
            log.warn("Could not load limit override for route {}: {}", routeId, e.toString());
            return cached != null ? cached.override() : null;
        }
    }

    private static String overrideKey(String routeId) {
        return "gk:limits:" + routeId;
    }
}
