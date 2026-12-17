package io.gatekeeper.config;

import java.util.ArrayList;
import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "gatekeeper")
public class GatekeeperProperties {

    /** Behaviour when Redis is down. Individual routes may override it. */
    private FailureMode redisFailureMode = FailureMode.FAIL_OPEN;
    /** How long a validated API key is trusted without asking Redis again. */
    private long keyCacheTtlMs = 5000;
    /** How long a route's limit overrides are cached locally. */
    private long limitsCacheTtlMs = 2000;
    /** Shown in the X-Gatekeeper-Instance response header, so you can see which instance answered. */
    private String instanceId = "local";
    private final Admin admin = new Admin();
    private List<RouteConfig> routes = new ArrayList<>();

    public FailureMode getRedisFailureMode() {
        return redisFailureMode;
    }

    public void setRedisFailureMode(FailureMode redisFailureMode) {
        this.redisFailureMode = redisFailureMode;
    }

    public long getKeyCacheTtlMs() {
        return keyCacheTtlMs;
    }

    public void setKeyCacheTtlMs(long keyCacheTtlMs) {
        this.keyCacheTtlMs = keyCacheTtlMs;
    }

    public long getLimitsCacheTtlMs() {
        return limitsCacheTtlMs;
    }

    public void setLimitsCacheTtlMs(long limitsCacheTtlMs) {
        this.limitsCacheTtlMs = limitsCacheTtlMs;
    }

    public String getInstanceId() {
        return instanceId;
    }

    public void setInstanceId(String instanceId) {
        this.instanceId = instanceId;
    }

    public Admin getAdmin() {
        return admin;
    }

    public List<RouteConfig> getRoutes() {
        return routes;
    }

    public void setRoutes(List<RouteConfig> routes) {
        this.routes = routes;
    }

    public static class Admin {
        private String username = "admin";
        private String password;
        /** HMAC secret for admin JWTs. At least 32 characters. */
        private String jwtSecret;
        private long tokenTtlSeconds = 3600;

        public String getUsername() {
            return username;
        }

        public void setUsername(String username) {
            this.username = username;
        }

        public String getPassword() {
            return password;
        }

        public void setPassword(String password) {
            this.password = password;
        }

        public String getJwtSecret() {
            return jwtSecret;
        }

        public void setJwtSecret(String jwtSecret) {
            this.jwtSecret = jwtSecret;
        }

        public long getTokenTtlSeconds() {
            return tokenTtlSeconds;
        }

        public void setTokenTtlSeconds(long tokenTtlSeconds) {
            this.tokenTtlSeconds = tokenTtlSeconds;
        }
    }
}
