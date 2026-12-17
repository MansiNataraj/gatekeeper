package io.gatekeeper.limiter;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import io.gatekeeper.config.Algorithm;
import io.gatekeeper.config.FailureMode;
import io.gatekeeper.config.GatekeeperProperties;
import io.gatekeeper.config.LimitSpec;
import io.gatekeeper.config.RouteConfig;
import io.gatekeeper.routes.EffectiveLimits;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;

/**
 * Applies a route's per-key and per-user limits to one request and decides what to do when the
 * shared store is unreachable (fail-open or fail-closed).
 */
@Service
public class RateLimitService {

    private static final Logger log = LoggerFactory.getLogger(RateLimitService.class);

    public enum Status {
        /** Within all limits. */
        ALLOWED,
        /** A limit was exceeded. */
        DENIED,
        /** Redis was down and the route fails open: the request passes without being counted. */
        DEGRADED,
        /** Redis was down and the route fails closed: the request is rejected. */
        UNAVAILABLE
    }

    /**
     * @param status   what to do with the request
     * @param scope    "key" or "user": which limit denied it (only when DENIED)
     * @param decision the deciding result: the denying one, or the tightest allowed one
     */
    public record Result(Status status, String scope, Decision decision) {
    }

    private final Map<Algorithm, RateLimiter> limiters = new EnumMap<>(Algorithm.class);
    private final GatekeeperProperties properties;
    private final Counter redisErrors;

    public RateLimitService(List<RateLimiter> limiterBeans, GatekeeperProperties properties, MeterRegistry meters) {
        for (RateLimiter limiter : limiterBeans) {
            limiters.put(limiter.algorithm(), limiter);
        }
        this.properties = properties;
        this.redisErrors = Counter.builder("gatekeeper.redis.errors")
                .description("Rate limiter calls that failed because Redis was unreachable")
                .register(meters);
    }

    public Result check(RouteConfig route, String keyId, String userId, EffectiveLimits limits) {
        try {
            Decision tightest = null;
            String tightestScope = null;

            if (limits.key() != null) {
                Decision decision = limiterFor(limits.key()).check(
                        redisKey(route.getId(), "key", keyId), limits.key());
                if (!decision.allowed()) {
                    return new Result(Status.DENIED, "key", decision);
                }
                tightest = decision;
                tightestScope = "key";
            }

            // Note: when the user limit denies, the token or slot already taken by the key limit is
            // not given back. That slightly over-counts the key, which is the safe direction.
            if (limits.user() != null) {
                Decision decision = limiterFor(limits.user()).check(
                        redisKey(route.getId(), "user", userId), limits.user());
                if (!decision.allowed()) {
                    return new Result(Status.DENIED, "user", decision);
                }
                if (tightest == null || decision.remaining() < tightest.remaining()) {
                    tightest = decision;
                    tightestScope = "user";
                }
            }

            return new Result(Status.ALLOWED, tightestScope, tightest);
        } catch (RuntimeException e) {
            redisErrors.increment();
            FailureMode mode = route.getFailureMode() != null
                    ? route.getFailureMode() : properties.getRedisFailureMode();
            log.warn("Rate limiter store unavailable on route {} ({}): {}", route.getId(), mode, e.toString());
            return new Result(mode == FailureMode.FAIL_OPEN ? Status.DEGRADED : Status.UNAVAILABLE, null, null);
        }
    }

    private RateLimiter limiterFor(LimitSpec spec) {
        RateLimiter limiter = limiters.get(spec.getAlgorithm());
        if (limiter == null) {
            throw new IllegalStateException("no limiter for " + spec.getAlgorithm());
        }
        return limiter;
    }

    static String redisKey(String routeId, String scope, String id) {
        return "gk:rl:" + routeId + ":" + scope + ":" + id;
    }
}
