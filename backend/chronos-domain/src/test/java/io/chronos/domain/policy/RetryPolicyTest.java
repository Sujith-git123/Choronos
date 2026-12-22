package io.chronos.domain.policy;

import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RetryPolicyTest {

    @Test
    void computesExponentialBackoffWithoutJitter() {
        RetryPolicy policy = new RetryPolicy(Duration.ofSeconds(1), Duration.ofSeconds(60), false);

        assertThat(policy.nextDelay(1, () -> 0.5)).isEqualTo(Duration.ofSeconds(1));
        assertThat(policy.nextDelay(2, () -> 0.5)).isEqualTo(Duration.ofSeconds(2));
        assertThat(policy.nextDelay(3, () -> 0.5)).isEqualTo(Duration.ofSeconds(4));
        assertThat(policy.nextDelay(4, () -> 0.5)).isEqualTo(Duration.ofSeconds(8));
        assertThat(policy.nextDelay(10, () -> 0.5)).isEqualTo(Duration.ofSeconds(60));
    }

    @Test
    void appliesFullJitterWithinExpectedBounds() {
        RetryPolicy policy = new RetryPolicy(Duration.ofSeconds(1), Duration.ofSeconds(60), true);

        assertThat(policy.nextDelay(3, () -> 0.5)).isEqualTo(Duration.ofSeconds(2));
        assertThat(policy.nextDelay(3, () -> 1.0)).isEqualTo(Duration.ofSeconds(4));
        assertThat(policy.nextDelay(3, () -> 0.0)).isEqualTo(Duration.ofMillis(1));
    }

    @Test
    void rejectsOverflowingOrInvalidAttemptNumbers() {
        RetryPolicy policy = RetryPolicy.DEFAULT;
        assertThatThrownBy(() -> policy.nextDelay(0, () -> 0.5)).isInstanceOf(IllegalArgumentException.class);
        assertThat(policy.nextDelay(100, () -> 1.0)).isEqualTo(Duration.ofSeconds(60));
    }
}
