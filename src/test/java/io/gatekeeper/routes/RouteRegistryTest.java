package io.gatekeeper.routes;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;

import io.gatekeeper.config.GatekeeperProperties;
import io.gatekeeper.config.RouteConfig;

class RouteRegistryTest {

    private static RouteConfig route(String id, String prefix) {
        RouteConfig route = new RouteConfig();
        route.setId(id);
        route.setPathPrefix(prefix);
        route.setUpstream("http://upstream");
        return route;
    }

    private RouteRegistry registry(RouteConfig... routes) {
        GatekeeperProperties properties = new GatekeeperProperties();
        properties.getRoutes().addAll(java.util.List.of(routes));
        return new RouteRegistry(properties, mock(StringRedisTemplate.class));
    }

    @Test
    void matchesExactPrefixAndSubPaths() {
        RouteRegistry registry = registry(route("orders", "/api/orders"));

        assertThat(registry.match("/api/orders")).isPresent();
        assertThat(registry.match("/api/orders/42")).isPresent();
        assertThat(registry.match("/api/orders/42/items")).isPresent();
    }

    @Test
    void doesNotMatchAPrefixInTheMiddleOfASegment() {
        RouteRegistry registry = registry(route("orders", "/api/orders"));

        assertThat(registry.match("/api/orders-archive")).isEmpty();
        assertThat(registry.match("/api/order")).isEmpty();
    }

    @Test
    void longestPrefixWins() {
        RouteRegistry registry = registry(route("api", "/api"), route("orders", "/api/orders"));

        assertThat(registry.match("/api/orders/1").orElseThrow().getId()).isEqualTo("orders");
        assertThat(registry.match("/api/other").orElseThrow().getId()).isEqualTo("api");
    }

    @Test
    void unknownPathMatchesNothing() {
        assertThat(registry(route("orders", "/api/orders")).match("/nope")).isEmpty();
    }

    @Test
    void findsRouteById() {
        RouteRegistry registry = registry(route("orders", "/api/orders"));

        assertThat(registry.byId("orders")).isPresent();
        assertThat(registry.byId("missing")).isEmpty();
    }
}
