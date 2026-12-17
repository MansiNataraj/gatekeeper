package io.gatekeeper.config;

/** The rate-limiting algorithm used for one limit. */
public enum Algorithm {
    TOKEN_BUCKET,
    SLIDING_WINDOW
}
