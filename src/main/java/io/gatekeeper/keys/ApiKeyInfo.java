package io.gatekeeper.keys;

/** An API key's public details. The raw key itself is never stored, only its SHA-256 hash. */
public record ApiKeyInfo(String id, String name, String userId, long createdAtMs, boolean revoked) {
}
