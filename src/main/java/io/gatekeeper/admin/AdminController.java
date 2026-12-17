package io.gatekeeper.admin;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import io.gatekeeper.config.FailureMode;
import io.gatekeeper.config.GatekeeperProperties;
import io.gatekeeper.config.LimitSpec;
import io.gatekeeper.config.RouteConfig;
import io.gatekeeper.keys.ApiKeyInfo;
import io.gatekeeper.keys.ApiKeyService;
import io.gatekeeper.keys.CreatedApiKey;
import io.gatekeeper.routes.EffectiveLimits;
import io.gatekeeper.routes.RouteRegistry;
import io.gatekeeper.routes.RouteRegistry.LimitsOverride;
import io.gatekeeper.stats.StatsService;

/** The admin API: log in, manage API keys, change limits per route, read live stats. */
@RestController
@RequestMapping("/admin")
public class AdminController {

    public record LoginRequest(String username, String password) {
    }

    public record LoginResponse(String token, long expiresInSeconds) {
    }

    public record CreateKeyRequest(String name, String userId) {
    }

    public record RouteView(String id, String pathPrefix, String upstream, FailureMode failureMode,
                            LimitSpec defaultKeyLimit, LimitSpec defaultUserLimit,
                            LimitsOverride override, LimitSpec effectiveKeyLimit, LimitSpec effectiveUserLimit) {
    }

    private final GatekeeperProperties properties;
    private final JwtService jwt;
    private final ApiKeyService keys;
    private final RouteRegistry routes;
    private final StatsService stats;

    public AdminController(GatekeeperProperties properties, JwtService jwt, ApiKeyService keys,
                           RouteRegistry routes, StatsService stats) {
        this.properties = properties;
        this.jwt = jwt;
        this.keys = keys;
        this.routes = routes;
        this.stats = stats;
    }

    @PostMapping("/login")
    public ResponseEntity<?> login(@RequestBody LoginRequest request) {
        GatekeeperProperties.Admin admin = properties.getAdmin();
        boolean ok = request.username() != null && request.password() != null
                && constantTimeEquals(admin.getUsername(), request.username())
                && constantTimeEquals(admin.getPassword(), request.password());
        if (!ok) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("error", "invalid_credentials", "message", "Wrong username or password"));
        }
        return ResponseEntity.ok(new LoginResponse(jwt.issue(admin.getUsername()), jwt.ttlSeconds()));
    }

    @GetMapping("/keys")
    public List<ApiKeyInfo> listKeys() {
        return keys.list();
    }

    @PostMapping("/keys")
    public ResponseEntity<CreatedApiKey> createKey(@RequestBody CreateKeyRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(keys.create(request.name(), request.userId()));
    }

    @DeleteMapping("/keys/{id}")
    public ResponseEntity<?> revokeKey(@PathVariable String id) {
        if (!keys.revoke(id)) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(Map.of("error", "not_found", "message", "No such key"));
        }
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/routes")
    public List<RouteView> listRoutes() {
        List<RouteView> views = new ArrayList<>();
        for (RouteConfig route : routes.all()) {
            views.add(view(route));
        }
        return views;
    }

    @PutMapping("/routes/{id}/limits")
    public ResponseEntity<?> setLimits(@PathVariable String id, @RequestBody LimitsOverride override) {
        RouteConfig route = routes.byId(id).orElse(null);
        if (route == null) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(Map.of("error", "not_found", "message", "No such route"));
        }
        if (override.key() == null && override.user() == null) {
            throw new IllegalArgumentException("send a key limit, a user limit, or both");
        }
        if (override.key() != null) {
            override.key().validate();
        }
        if (override.user() != null) {
            override.user().validate();
        }
        routes.setOverride(id, override);
        return ResponseEntity.ok(view(route));
    }

    @DeleteMapping("/routes/{id}/limits")
    public ResponseEntity<?> resetLimits(@PathVariable String id) {
        RouteConfig route = routes.byId(id).orElse(null);
        if (route == null) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(Map.of("error", "not_found", "message", "No such route"));
        }
        routes.clearOverride(id);
        return ResponseEntity.ok(view(route));
    }

    @GetMapping("/stats")
    public StatsService.Snapshot stats() {
        return stats.snapshot();
    }

    private RouteView view(RouteConfig route) {
        EffectiveLimits effective = routes.effectiveLimits(route);
        FailureMode mode = route.getFailureMode() != null ? route.getFailureMode() : properties.getRedisFailureMode();
        return new RouteView(route.getId(), route.getPathPrefix(), route.getUpstream(), mode,
                route.getKeyLimit(), route.getUserLimit(), routes.currentOverride(route.getId()),
                effective.key(), effective.user());
    }

    private static boolean constantTimeEquals(String a, String b) {
        return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
    }
}
