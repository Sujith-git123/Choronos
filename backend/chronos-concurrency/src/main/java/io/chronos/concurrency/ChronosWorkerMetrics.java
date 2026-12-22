package io.chronos.concurrency;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;

/**
 * Lock-free concurrent metrics collector for a Chronos worker pool.
 *
 * <p>Uses {@link LongAdder} for high-frequency monotonic event counters (reduces CAS contention
 * via striped cells across worker threads) and {@link AtomicInteger} for the exact in-flight gauge.
 */
public final class ChronosWorkerMetrics {
    private final LongAdder submitted = new LongAdder();
    private final LongAdder completed = new LongAdder();
    private final LongAdder failed = new LongAdder();
    private final LongAdder retried = new LongAdder();
    private final LongAdder cancelled = new LongAdder();
    private final AtomicLong rejected = new AtomicLong();
    private final AtomicLong fencedOut = new AtomicLong();
    private final AtomicInteger currentlyExecuting = new AtomicInteger();

    private final ConcurrentHashMap<String, LongAdder> completedByType = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, LongAdder> failedByType = new ConcurrentHashMap<>();

    public void recordSubmitted() { submitted.increment(); }
    public void recordExecutionStarted() { currentlyExecuting.incrementAndGet(); }

    public void recordCompleted(String jobType) {
        currentlyExecuting.decrementAndGet();
        completed.increment();
        completedByType.computeIfAbsent(jobType, k -> new LongAdder()).increment();
    }

    public void recordFailed(String jobType) {
        currentlyExecuting.decrementAndGet();
        failed.increment();
        failedByType.computeIfAbsent(jobType, k -> new LongAdder()).increment();
    }

    public void recordCancelled() {
        currentlyExecuting.decrementAndGet();
        cancelled.increment();
    }

    public void recordRetried() { retried.increment(); }
    public void recordRejected() { rejected.incrementAndGet(); }
    public void recordFencedOut() { fencedOut.incrementAndGet(); }

    public long totalSubmitted() { return submitted.sum(); }
    public long totalCompleted() { return completed.sum(); }
    public long totalFailed() { return failed.sum(); }
    public long totalRetried() { return retried.sum(); }
    public long totalCancelled() { return cancelled.sum(); }
    public long totalRejected() { return rejected.get(); }
    public long totalFencedOut() { return fencedOut.get(); }
    public int currentlyExecuting() { return currentlyExecuting.get(); }

    public long completedForType(String jobType) {
        LongAdder adder = completedByType.get(jobType);
        return adder == null ? 0L : adder.sum();
    }

    public long failedForType(String jobType) {
        LongAdder adder = failedByType.get(jobType);
        return adder == null ? 0L : adder.sum();
    }

    public Snapshot snapshot() {
        return new Snapshot(
                totalSubmitted(),
                totalCompleted(),
                totalFailed(),
                totalRetried(),
                totalCancelled(),
                totalRejected(),
                totalFencedOut(),
                currentlyExecuting()
        );
    }

    public record Snapshot(
            long submitted,
            long completed,
            long failed,
            long retried,
            long cancelled,
            long rejected,
            long fencedOut,
            int currentlyExecuting
    ) {
    }
}
