package io.gatekeeper.config;

/** One proxied route: which paths it matches, where they go, and how they are limited. */
public class RouteConfig {

    private String id;
    private String pathPrefix;
    private String upstream;
    private boolean stripPrefix = true;
    /** Limit applied per API key. Null means no per-key limit. */
    private LimitSpec keyLimit;
    /** Limit applied per user (shared by all keys owned by that user). Null means no per-user limit. */
    private LimitSpec userLimit;
    /** Overrides the global failure mode for this route. */
    private FailureMode failureMode;

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getPathPrefix() {
        return pathPrefix;
    }

    public void setPathPrefix(String pathPrefix) {
        this.pathPrefix = pathPrefix;
    }

    public String getUpstream() {
        return upstream;
    }

    public void setUpstream(String upstream) {
        this.upstream = upstream;
    }

    public boolean isStripPrefix() {
        return stripPrefix;
    }

    public void setStripPrefix(boolean stripPrefix) {
        this.stripPrefix = stripPrefix;
    }

    public LimitSpec getKeyLimit() {
        return keyLimit;
    }

    public void setKeyLimit(LimitSpec keyLimit) {
        this.keyLimit = keyLimit;
    }

    public LimitSpec getUserLimit() {
        return userLimit;
    }

    public void setUserLimit(LimitSpec userLimit) {
        this.userLimit = userLimit;
    }

    public FailureMode getFailureMode() {
        return failureMode;
    }

    public void setFailureMode(FailureMode failureMode) {
        this.failureMode = failureMode;
    }
}
