package io.chronos.concurrency;

import io.chronos.domain.model.JobPriority;
import io.chronos.domain.policy.AgingPolicy;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class PrioritizedRunnableTest {

    @Test
    void agingComparatorIsStableAndRanksStarvedLowAboveFreshHigh() {
        Instant t0 = Instant.parse("2026-12-22T12:00:00Z");
        Instant tLater = t0.plusSeconds(500);
        AgingPolicy policy = AgingPolicy.DEFAULT;

        PrioritizedRunnable freshHigh = new PrioritizedRunnable(
                UUID.randomUUID(), "EMAIL_SIMULATION", JobPriority.HIGH, t0, policy, () -> {});
        PrioritizedRunnable starvedLow = new PrioritizedRunnable(
                UUID.randomUUID(), "EMAIL_SIMULATION", JobPriority.LOW, t0.minusSeconds(120), policy, () -> {});
        PrioritizedRunnable freshLow = new PrioritizedRunnable(
                UUID.randomUUID(), "EMAIL_SIMULATION", JobPriority.LOW, t0, policy, () -> {});

        Comparator<Runnable> cmpAtT0 = PrioritizedRunnable.agingComparator(policy, Clock.fixed(t0, ZoneOffset.UTC));
        Comparator<Runnable> cmpLater = PrioritizedRunnable.agingComparator(policy, Clock.fixed(tLater, ZoneOffset.UTC));

        // Starved LOW (available 120s earlier) strictly beats fresh HIGH
        assertThat(cmpAtT0.compare(starvedLow, freshHigh)).isLessThan(0);
        assertThat(cmpAtT0.compare(freshHigh, freshLow)).isLessThan(0);

        // Strictly time-invariant: advancing clock never flips heap order of existing elements
        assertThat(cmpLater.compare(starvedLow, freshHigh)).isEqualTo(cmpAtT0.compare(starvedLow, freshHigh));
        assertThat(cmpLater.compare(freshHigh, freshLow)).isEqualTo(cmpAtT0.compare(freshHigh, freshLow));
    }
}
