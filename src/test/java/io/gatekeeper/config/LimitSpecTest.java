package io.gatekeeper.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class LimitSpecTest {

    @Test
    void validSpecPasses() {
        new LimitSpec(Algorithm.SLIDING_WINDOW, 10, 60, null).validate();
        new LimitSpec(Algorithm.TOKEN_BUCKET, 10, 60, 25).validate();
    }

    @Test
    void zeroLimitIsRejected() {
        assertThatThrownBy(() -> new LimitSpec(Algorithm.TOKEN_BUCKET, 0, 60, null).validate())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("limit");
    }

    @Test
    void zeroWindowIsRejected() {
        assertThatThrownBy(() -> new LimitSpec(Algorithm.TOKEN_BUCKET, 10, 0, null).validate())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("windowSeconds");
    }

    @Test
    void nonPositiveBurstIsRejected() {
        assertThatThrownBy(() -> new LimitSpec(Algorithm.TOKEN_BUCKET, 10, 60, 0).validate())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("burst");
    }

    @Test
    void missingAlgorithmIsRejected() {
        assertThatThrownBy(() -> new LimitSpec(null, 10, 60, null).validate())
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void effectiveBurstFallsBackToLimit() {
        assertThat(new LimitSpec(Algorithm.TOKEN_BUCKET, 10, 60, null).effectiveBurst()).isEqualTo(10);
        assertThat(new LimitSpec(Algorithm.TOKEN_BUCKET, 10, 60, 40).effectiveBurst()).isEqualTo(40);
    }
}
