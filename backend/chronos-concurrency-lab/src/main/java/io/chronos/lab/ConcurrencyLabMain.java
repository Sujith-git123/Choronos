package io.chronos.lab;

import java.time.Duration;

/**
 * CLI entry point running all isolated concurrency experiments and printing live measurements.
 */
public final class ConcurrencyLabMain {
    private ConcurrencyLabMain() {
    }

    public static void main(String[] args) throws InterruptedException {
        System.out.println("=== Chronos Concurrency Lab (Live Measurements) ===\n");

        System.out.println("1. Deadlock Demo & Fixes");
        DeadlockLab.DeadlockReport report = DeadlockLab.triggerAndDetectDeadlock(Duration.ofSeconds(3));
        System.out.println("   Detected deadlock: " + report.detected());
        System.out.println("   Global lock ordering completed: " + DeadlockLab.runWithConsistentLockOrdering(1_000));
        System.out.println("   tryLock backoff completed: " + DeadlockLab.runWithTryLockBackoff(1_000));

        System.out.println("\n2. Race Condition Experiment (8 threads x 50,000 increments)");
        for (RaceConditionLab.ExperimentResult r : RaceConditionLab.runAll(8, 50_000)) {
            System.out.printf("   %-20s expected=%d actual=%d lost=%d time=%dms ops/s=%.0f%n",
                    r.strategy(), r.expected(), r.actual(), r.lostUpdates(), r.elapsedMillis(), r.opsPerSec());
        }

        System.out.println("\n3. Concurrent Maps (8 threads x 20,000 put+get)");
        for (ConcurrentStructuresLab.BenchmarkResult r : ConcurrentStructuresLab.compareMaps(8, 20_000)) {
            System.out.printf("   %-30s ops=%d time=%dms ops/s=%.0f%n",
                    r.structure(), r.totalOperations(), r.elapsedMillis(), r.opsPerSec());
        }

        System.out.println("\n4. Bounded Queues (cap=128, 4p/4c x 10,000 items)");
        for (ConcurrentStructuresLab.BenchmarkResult r : ConcurrentStructuresLab.compareQueues(128, 4, 10_000)) {
            System.out.printf("   %-30s ops=%d time=%dms ops/s=%.0f%n",
                    r.structure(), r.totalOperations(), r.elapsedMillis(), r.opsPerSec());
        }

        System.out.println("\n5. Counters Under Contention (8 threads x 200,000 increments)");
        for (ConcurrentStructuresLab.BenchmarkResult r : ConcurrentStructuresLab.compareCounters(8, 200_000)) {
            System.out.printf("   %-30s ops=%d time=%dms ops/s=%.0f%n",
                    r.structure(), r.totalOperations(), r.elapsedMillis(), r.opsPerSec());
        }
    }
}
