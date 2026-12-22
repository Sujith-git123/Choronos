package io.chronos.domain.spi;

import io.chronos.domain.exception.JobCancelledException;
import io.chronos.domain.model.CancelReason;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Execution context passed to a {@link JobHandler}.
 * Supports thread-safe cooperative cancellation without busy-waiting or uninterruptible sleeps.
 */
public final class JobContext {
    private final UUID jobId;
    private final String jobType;
    private final String payloadJson;
    private final long executionGeneration;
    private final int attemptNumber;
    private final String idempotencyKey;
    private final String workerId;
    private final Instant deadline;
    private final AtomicBoolean cancelled = new AtomicBoolean(false);
    private final AtomicReference<CancelReason> cancelReason = new AtomicReference<>();
    private final CountDownLatch cancelLatch = new CountDownLatch(1);

    public JobContext(
            UUID jobId,
            String jobType,
            String payloadJson,
            long executionGeneration,
            int attemptNumber,
            String idempotencyKey,
            String workerId,
            Instant deadline
    ) {
        this.jobId = Objects.requireNonNull(jobId, "jobId must not be null");
        this.jobType = Objects.requireNonNull(jobType, "jobType must not be null");
        this.payloadJson = (payloadJson == null || payloadJson.isBlank()) ? "{}" : payloadJson;
        this.executionGeneration = executionGeneration;
        this.attemptNumber = attemptNumber;
        this.idempotencyKey = Objects.requireNonNull(idempotencyKey, "idempotencyKey must not be null");
        this.workerId = Objects.requireNonNull(workerId, "workerId must not be null");
        this.deadline = Objects.requireNonNull(deadline, "deadline must not be null");
    }

    public UUID jobId() { return jobId; }
    public String jobType() { return jobType; }
    public String payloadJson() { return payloadJson; }
    public long executionGeneration() { return executionGeneration; }
    public int attemptNumber() { return attemptNumber; }
    public String idempotencyKey() { return idempotencyKey; }
    public String workerId() { return workerId; }
    public Instant deadline() { return deadline; }

    /**
     * Signals cooperative cancellation. Idempotent; only the first reason is recorded.
     */
    public boolean requestCancel(CancelReason reason) {
        Objects.requireNonNull(reason, "reason must not be null");
        if (cancelled.compareAndSet(false, true)) {
            cancelReason.set(reason);
            cancelLatch.countDown();
            return true;
        }
        return false;
    }

    public boolean isCancelled() {
        return cancelled.get() || Thread.currentThread().isInterrupted();
    }

    public CancelReason cancelReason() {
        CancelReason reason = cancelReason.get();
        if (reason != null) {
            return reason;
        }
        return Thread.currentThread().isInterrupted() ? CancelReason.SHUTDOWN : null;
    }

    public void throwIfCancelled() {
        if (cancelled.get()) {
            throw new JobCancelledException(cancelReason.get());
        }
        if (Thread.currentThread().isInterrupted()) {
            throw new JobCancelledException(CancelReason.SHUTDOWN);
        }
    }

    /**
     * Waits up to {@code duration} for a cancellation signal.
     * Preferred over {@code Thread.sleep} because cancellation wakes the handler immediately.
     */
    public boolean awaitCancellation(Duration duration) throws InterruptedException {
        Objects.requireNonNull(duration, "duration must not be null");
        if (duration.isZero() || duration.isNegative()) {
            return isCancelled();
        }
        return cancelLatch.await(duration.toNanos(), TimeUnit.NANOSECONDS);
    }

    /**
     * Returns an execution-scoped fencing key suitable for forwarding to idempotent downstream APIs.
     */
    public String fencedIdempotencyKey() {
        return idempotencyKey + ":" + executionGeneration;
    }
}
