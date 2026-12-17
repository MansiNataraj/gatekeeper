package io.gatekeeper.keys;

/** Returned once when a key is created: the only time the raw key is visible. */
public record CreatedApiKey(ApiKeyInfo info, String key) {
}
