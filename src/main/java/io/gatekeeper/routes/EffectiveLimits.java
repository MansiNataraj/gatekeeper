package io.gatekeeper.routes;

import io.gatekeeper.config.LimitSpec;

/** The limits in force for a route right now: configured defaults, possibly replaced through the admin API. */
public record EffectiveLimits(LimitSpec key, LimitSpec user) {
}
