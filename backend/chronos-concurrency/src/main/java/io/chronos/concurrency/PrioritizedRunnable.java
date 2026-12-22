package io.chronos.concurrency;

import io.chronos.domain.model.JobPriority;
import io.chronos.domain.policy.AgingPolicy;

import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Runnable wrapper carrying job priority, availability timestamp, and a monotonic FIFO sequence
 * so {@link BoundedPriorityBlockingQueue} can rank {@link java.util.concurrent.ThreadPoolExecutor} tasks safely.
 */
public final class PrioritizedRunnable implements Runnable {
    private static final AtomicLong SEQUENCE = new AtomicLong();

    private final UUID jobId;
    private final String jobType;
    private final JobPriority priority;
    private final Instant availableAt;
    private final long sequence;
    private final Runnable delegate;

    public PrioritizedRunnable(
            UUID jobId,
            String jobType,
            JobPriority priority,
            Instant availableAt,
            Runnable delegate
    ) {
        this.jobId = Objects.requireNonNull(jobId, "jobId must not be null");
        this.jobType = Objects.requireNonNull(jobType, "jobType must not be null");
        this.priority = Objects.requireNonNull(priority, "priority must not be null");
        this.availableAt = Objects.requireNonNull(availableAt, "availableAt must not be null");
        this.sequence = SEQUENCE.getAndIncrement();
        this.delegate = Objects.requireNonNull(delegate, "delegate must not be null");
    }

    public UUID jobId() { return jobId; }
    public String jobType() { return jobType; }
    public JobPriority priority() { return priority; }
    public Instant availableAt() { return availableAt; }
    public long sequence() { return sequence; }

    @Override
    public void run() {
        delegate.run();
    }

    public static Comparator<Runnable> agingComparator(AgingPolicy agingPolicy, Clock clock) {
        Objects.requireNonNull(agingPolicy, "agingPolicy must not be null");
        Objects.requireNonNull(clock, "clock must not be null");
        return (r1, r2) -> {
            if (!(r1 instanceof PrioritizedRunnable p1) || !(r2 instanceof PrioritizedRunnable p2)) {
                return Boolean.compare(r2 instanceof PrioritizedRunnable, r1 instanceof PrioritizedRunnable);
            }
            Instant now = clock.instant();
            int score1 = agingPolicy.effectiveScore(p1.priority(), p1.availableAt(), now);
            int score2 = agingPolicy.effectiveScore(p2.priority(), p2.availableAt(), now);
            int cmp = Integer.compare(score2, score1);
            if (cmp != 0) {
                return cmp;
            }
            cmp = p1.availableAt().compareTo(p2.availableAt());
            if (cmp != 0) {
                return cmp;
            }
            return Long.compare(p1.sequence(), p2.sequence());
        };
    }
}
