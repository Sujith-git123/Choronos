package io.chronos.domain.policy;

import io.chronos.domain.model.JobPriority;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class AgingPolicyTest {

    private final AgingPolicy policy = AgingPolicy.DEFAULT; // interval=15s, boost=15, max=200

    @Test
    void freshPriorityOrderingFollowsBaseWeights() {
        Instant now = Instant.parse("2026-12-22T10:00:00Z");
        int high = policy.effectiveScore(JobPriority.HIGH, now, now);
        int medium = policy.effectiveScore(JobPriority.MEDIUM, now, now);
        int low = policy.effectiveScore(JobPriority.LOW, now, now);

        assertThat(high).isEqualTo(100);
        assertThat(medium).isEqualTo(50);
        assertThat(low).isEqualTo(10);
        assertThat(high).isGreaterThan(medium).isGreaterThan(low);
    }

    @Test
    void lowPriorityJobEventuallyOutranksFreshHighPriorityJob() {
        Instant now = Instant.parse("2026-12-22T10:05:00Z");
        Instant freshHighAvailable = now;
        Instant starvedLowAvailable = now.minus(Duration.ofSeconds(105)); // 7 intervals -> +105 boost

        int highScore = policy.effectiveScore(JobPriority.HIGH, freshHighAvailable, now);
        int lowScore = policy.effectiveScore(JobPriority.LOW, starvedLowAvailable, now);

        assertThat(lowScore).isEqualTo(115);
        assertThat(lowScore).isGreaterThan(highScore);
    }

    @Test
    void boostIsCappedAtMaxBoost() {
        Instant now = Instant.parse("2026-12-22T12:00:00Z");
        Instant veryOld = now.minus(Duration.ofHours(5));

        assertThat(policy.effectiveScore(JobPriority.LOW, veryOld, now)).isEqualTo(210);
    }

    @Test
    void futureScheduledJobGetsZeroBoost() {
        Instant now = Instant.parse("2026-12-22T10:00:00Z");
        Instant future = now.plus(Duration.ofMinutes(10));

        assertThat(policy.effectiveScore(JobPriority.MEDIUM, future, now)).isEqualTo(50);
    }
}
