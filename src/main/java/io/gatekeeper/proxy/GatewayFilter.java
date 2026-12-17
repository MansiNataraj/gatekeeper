package io.gatekeeper.proxy;

import java.io.IOException;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import io.gatekeeper.config.GatekeeperProperties;
import io.gatekeeper.config.RouteConfig;
import io.gatekeeper.keys.ApiKeyInfo;
import io.gatekeeper.keys.ApiKeyService;
import io.gatekeeper.limiter.Decision;
import io.gatekeeper.limiter.RateLimitService;
import io.gatekeeper.routes.EffectiveLimits;
import io.gatekeeper.routes.RouteRegistry;
import io.gatekeeper.stats.StatsRecorder;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * The gateway itself: match a route, authenticate the API key, apply the rate limits, then proxy.
 * Everything under /admin and /actuator is left to the normal Spring handlers.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class GatewayFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(GatewayFilter.class);

    private final RouteRegistry routes;
    private final ApiKeyService keys;
    private final RateLimitService limiter;
    private final UpstreamProxy proxy;
    private final StatsRecorder stats;
    private final MeterRegistry meters;
    private final GatekeeperProperties properties;

    public GatewayFilter(RouteRegistry routes, ApiKeyService keys, RateLimitService limiter, UpstreamProxy proxy,
                         StatsRecorder stats, MeterRegistry meters, GatekeeperProperties properties) {
        this.routes = routes;
        this.keys = keys;
        this.limiter = limiter;
        this.proxy = proxy;
        this.stats = stats;
        this.meters = meters;
        this.properties = properties;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        return path.startsWith("/admin") || path.startsWith("/actuator") || path.equals("/error");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        response.setHeader("X-Gatekeeper-Instance", properties.getInstanceId());

        String uri = request.getRequestURI();
        if (uri.contains("/../") || uri.endsWith("/..") || uri.contains("//")) {
            count("none", "not_found");
            error(response, 400, "bad_path", "Path must not contain '..' or empty segments");
            return;
        }

        Optional<RouteConfig> matched = routes.match(uri);
        if (matched.isEmpty()) {
            count("none", "not_found");
            error(response, 404, "no_route", "No route matches " + request.getRequestURI());
            return;
        }
        RouteConfig route = matched.get();

        String rawKey = request.getHeader("X-API-Key");
        if (rawKey == null || rawKey.isBlank()) {
            count(route.getId(), "unauthorized");
            error(response, 401, "missing_api_key", "Send your API key in the X-API-Key header");
            return;
        }

        ApiKeyInfo key;
        try {
            Optional<ApiKeyInfo> found = keys.authenticate(rawKey.trim());
            if (found.isEmpty()) {
                count(route.getId(), "unauthorized");
                error(response, 401, "invalid_api_key", "Unknown or revoked API key");
                return;
            }
            key = found.get();
        } catch (RuntimeException e) {
            // Redis is down and this key is not in the local cache: it cannot be verified either way.
            log.warn("Could not verify API key on route {}: {}", route.getId(), e.toString());
            count(route.getId(), "unavailable");
            response.setHeader("Retry-After", "1");
            error(response, 503, "auth_unavailable", "Cannot verify the API key right now");
            return;
        }

        EffectiveLimits limits = routes.effectiveLimits(route);
        RateLimitService.Result result = limiter.check(route, key.id(), key.userId(), limits);

        switch (result.status()) {
            case DENIED -> {
                Decision d = result.decision();
                stats.record(key.id(), true);
                count(route.getId(), "blocked");
                long retrySeconds = Math.max(1, (d.retryAfterMs() + 999) / 1000);
                response.setHeader("Retry-After", Long.toString(retrySeconds));
                rateLimitHeaders(response, d);
                response.setHeader("X-RateLimit-Scope", result.scope());
                error(response, 429, "rate_limit_exceeded",
                        "Rate limit exceeded for this " + result.scope() + ". Retry in " + retrySeconds + "s.");
            }
            case UNAVAILABLE -> {
                count(route.getId(), "unavailable");
                response.setHeader("Retry-After", "1");
                error(response, 503, "limiter_unavailable",
                        "Rate limiter is unreachable and this route fails closed");
            }
            case DEGRADED -> {
                response.setHeader("X-RateLimit-Status", "degraded");
                stats.record(key.id(), false);
                forward(request, response, route, key, "degraded");
            }
            case ALLOWED -> {
                if (result.decision() != null) {
                    rateLimitHeaders(response, result.decision());
                }
                stats.record(key.id(), false);
                forward(request, response, route, key, "allowed");
            }
        }
    }

    private void forward(HttpServletRequest request, HttpServletResponse response, RouteConfig route,
                         ApiKeyInfo key, String result) throws IOException {
        Timer.Sample sample = Timer.start(meters);
        try {
            proxy.forward(request, response, route, key.id(), key.userId());
            count(route.getId(), result);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            count(route.getId(), "upstream_error");
            error(response, 502, "upstream_error", "The upstream was interrupted");
        } catch (IOException | RuntimeException e) {
            log.warn("Upstream call failed on route {}: {}", route.getId(), e.toString());
            count(route.getId(), "upstream_error");
            if (!response.isCommitted()) {
                response.reset();
                response.setHeader("X-Gatekeeper-Instance", properties.getInstanceId());
                error(response, 502, "upstream_error", "The upstream did not answer");
            }
        } finally {
            sample.stop(Timer.builder("gatekeeper.upstream.latency")
                    .description("Time spent waiting for and relaying the upstream response")
                    .tag("route", route.getId())
                    .publishPercentileHistogram()
                    .register(meters));
        }
    }

    private void count(String routeId, String result) {
        meters.counter("gatekeeper.requests", "route", routeId, "result", result).increment();
    }

    private static void rateLimitHeaders(HttpServletResponse response, Decision d) {
        response.setHeader("X-RateLimit-Limit", Integer.toString(d.limit()));
        response.setHeader("X-RateLimit-Remaining", Long.toString(d.remaining()));
    }

    static void error(HttpServletResponse response, int status, String code, String message) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json");
        response.getWriter().write("{\"error\":\"" + code + "\",\"message\":\"" + message.replace("\"", "'") + "\"}");
    }
}
