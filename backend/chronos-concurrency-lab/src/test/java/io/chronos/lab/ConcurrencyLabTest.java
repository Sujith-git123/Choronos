package io.chronos.lab;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ConcurrencyLabTest {

    @Test
    @Timeout(10)
    void deadlockIsDeterministicallyDetectedAndBothFixesPreventIt() throws Exception {
        DeadlockLab.DeadlockReport report = DeadlockLab.triggerAndDetectDeadlock(Duration.ofSeconds(3));
        assertThat(report.detected()).isTrue();
        assertThat(report.deadlockedThreadIds()).hasSizeGreaterThanOrEqualTo(2);
        assertThat(report.threadDump()).contains("chronos-lab-deadlock");

        assertThat(DeadlockLab.runWithConsistentLockOrdering(500)).isEqualTo(1_000);
        assertThat(DeadlockLab.runWithTryLockBackoff(200)).isEqualTo(400);
    }

    @Test
    @Timeout(10)
    void synchronizedAtomicAndLockedCountersAlwaysExact() throws Exception {
        List<RaceConditionLab.ExperimentResult> results = RaceConditionLab.runAll(4, 25_000);
        assertThat(results).hasSize(4);

        for (RaceConditionLab.ExperimentResult r : results) {
            if (!r.strategy().startsWith("Unsafe")) {
                assertThat(r.actual()).as(r.strategy()).isEqualTo(r.expected());
                assertThat(r.lostUpdates()).as(r.strategy()).isZero();
            }
            assertThat(r.opsPerSec()).isGreaterThan(0.0);
        }
    }

    @Test
    @Timeout(15)
    void concurrentStructureBenchmarksReturnLivePositiveMetrics() throws Exception {
        var maps = ConcurrentStructuresLab.compareMaps(4, 5_000);
        var queues = ConcurrentStructuresLab.compareQueues(32, 2, 1_000);
        var counters = ConcurrentStructuresLab.compareCounters(4, 25_000);

        assertThat(maps).allSatisfy(r -> assertThat(r.opsPerSec()).isGreaterThan(0.0));
        assertThat(queues).allSatisfy(r -> assertThat(r.opsPerSec()).isGreaterThan(0.0));
        assertThat(counters).allSatisfy(r -> assertThat(r.opsPerSec()).isGreaterThan(0.0));
    }
}
