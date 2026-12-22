package io.chronos.concurrency;

import io.chronos.domain.model.JobPriority;
import io.chronos.domain.policy.AgingPolicy;

import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Runnable wrapper carrying an immutable virtual scheduling timestamp so
 * {@link BoundedPriorityBlockingQueue} preserves its binary heap invariant over time.
 *
 * <p><b>Why not compute {@code clock.instant()} inside the comparator?</b>
 * Java's {@link java.util.PriorityQueue} assumes keys do not mutate while residing in the heap.
 * Using a fixed virtual deadline ({@code availableAt - baseWeight * weightUnit}) achieves equivalent
 * anti-starvation aging mathematically: a {@code LOW} job waiting long enough naturally achieves
 * an earlier virtual timestamp than a newly arriving {@code HIGH} job — with a strictly stable comparator.
 */
public final class PrioritizedRunnable implements Runnable {
    private static final AtomicLong SEQUENCE = new AtomicLong();

    private final UUID jobId;
    private final String jobType;
    private final JobPriority priority;
    private final Instant availableAt;
    private final long virtualRankNanos;
    private final long sequence;
    private final Runnable delegate;
    private final AtomicBoolean rejected = new AtomicBoolean(false);

    public PrioritizedRunnable(
            UUID jobId,
            String jobType,
            JobPriority priority,
            Instant availableAt,
            Runnable delegate
    ) {
        this(jobId, jobType, priority, availableAt, AgingPolicy.DEFAULT, delegate);
    }

    public PrioritizedRunnable(
            UUID jobId,
            String jobType,
            JobPriority priority,
            Instant availableAt,
            AgingPolicy agingPolicy,
            Runnable delegate
    ) {
        this.jobId = Objects.requireNonNull(jobId, "jobId must not be null");
        this.jobType = Objects.requireNonNull(jobType, "jobType must not be null");
        this.priority = Objects.requireNonNull(priority, "priority must not be null");
        this.availableAt = Objects.requireNonNull(availableAt, "availableAt must not be null");
        Objects.requireNonNull(agingPolicy, "agingPolicy must not be null");
        this.sequence = SEQUENCE.getAndIncrement();
        this.delegate = Objects.requireNonNull(delegate, "delegate must not be null");

        double secondsPerWeightPoint = agingPolicy.agingBoost() == 0
                ? 0.0
                : (agingPolicy.agingInterval().toMillis() / 1000.0) / agingPolicy.agingBoost();
        long leadNanos = Math.round(priority.baseWeight() * secondsPerWeightPoint * 1_000_000_000.0);
        long availNanos = availableAt.getEpochSecond() * 1_000_000_000L + availableAt.getNano();
        this.virtualRankNanos = availNanos - leadNanos;
    }

    public UUID jobId() { return jobId; }
    public String jobType() { return jobType; }
    public JobPriority priority() { return priority; }
    public Instant availableAt() { return availableAt; }
    public long virtualRankNanos() { return virtualRankNanos; }
    public long sequence() { return sequence; }

    void markRejected() { rejected.set(true); }
    boolean wasRejected() { return rejected.get(); }

    @Override
    public void run() {
        delegate.run();
    }

    /**
     * Strictly time-invariant comparator safe for {@link java.util.PriorityQueue} binary heaps.
     * Lower {@code virtualRankNanos} runs first; ties break by {@code availableAt}, then FIFO {@code sequence}.
     */
    public static Comparator<Runnable> agingComparator(AgingPolicy agingPolicy, Clock clock) {
        Objects.requireNonNull(agingPolicy, "agingPolicy must not be null");
        Objects.requireNonNull(clock, "clock must not be null");
        return (r1, r2) -> {
            if (!(r1 instanceof PrioritizedRunnable p1) || !(r2 instanceof PrioritizedRunnable p2)) {
                return Boolean.compare(r2 instanceof PrioritizedRunnable, r1 instanceof PrioritizedRunnable);
            }
            int cmp = Long.compare(p1.virtualRankNanos, p2.virtualRankNanos);
            if (cmp != 0) {
                return cmp;
            }
            cmp = p1.availableAt.compareTo(p2.availableAt);
            if (cmp != 0) {
                return cmp;
            }
            return Long.compare(p1.sequence, p2.sequence);
        };
    }
}
