package io.chronos.coordination;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Authoritative distributed coordination contract backed by PostgreSQL ACID transactions.
 * All completion, failure, cancellation, and release calls enforce fencing via {@code executionGeneration}.
 */
public interface CoordinationRepository {

    record WorkerRegistration(
            String workerId,
            String hostname,
            int pid,
            int poolCoreSize,
            int poolMaxSize,
            int queueCapacity
    ) {
    }

    record HeartbeatMetrics(
            int activeThreads,
            int queuedTasks,
            long completedTasks,
            long failedTasks,
            double cpuUsagePct,
            long memoryUsedBytes,
            long memoryMaxBytes
    ) {
    }

    void registerWorker(WorkerRegistration registration);

    void updateWorkerStatus(String workerId, String status);

    void recordWorkerHeartbeat(String workerId, HeartbeatMetrics metrics);

    /**
     * Atomically claims up to {@code batchSize} eligible jobs with {@code FOR UPDATE SKIP LOCKED},
     * incrementing {@code execution_generation} for every claimed row.
     */
    List<ClaimedJob> claimBatch(
            String workerId,
            int batchSize,
            int leaseSeconds,
            int agingIntervalSeconds,
            int agingBoost,
            int maxBoost
    );

    /**
     * Pairwise lease renewal matching {@code (job_id, execution_generation)} exactly.
     * Also returns piggybacked {@code CANCEL_REQUESTED} signals and fenced-out job IDs.
     */
    LeaseRenewalResult renewLeases(String workerId, List<ExecutionToken> activeTokens, int leaseSeconds);

    /**
     * Marks a job {@code COMPLETED} if and only if {@code (workerId, executionGeneration)} still owns the lease.
     *
     * @return {@code true} if authoritative completion committed, {@code false} if fenced out
     */
    boolean completeJob(
            UUID jobId,
            String workerId,
            long executionGeneration,
            UUID executionId,
            String resultJson,
            long durationMs
    );

    /**
     * Records a transient retryable failure and moves the job to {@code RETRY_WAIT} (fenced).
     */
    boolean scheduleRetry(
            UUID jobId,
            String workerId,
            long executionGeneration,
            UUID executionId,
            String errorCode,
            String errorClass,
            String errorMessage,
            Instant nextAvailableAt,
            long durationMs
    );

    /**
     * Records a permanent/exhausted failure and atomically transitions {@code FAILED -> DEAD_LETTER} (fenced).
     */
    boolean moveToDeadLetter(
            UUID jobId,
            String workerId,
            long executionGeneration,
            UUID executionId,
            String reasonCode,
            String errorClass,
            String errorMessage,
            boolean retryable,
            long durationMs,
            String executionStatus
    );

    /**
     * Confirms cooperative cancellation of a running job (fenced).
     */
    boolean confirmCancelled(
            UUID jobId,
            String workerId,
            long executionGeneration,
            UUID executionId,
            long durationMs
    );

    /**
     * Immediately releases an unstarted local lease back to {@code QUEUED} (backpressure / graceful shutdown).
     */
    boolean releaseUnstartedLease(UUID jobId, String workerId, long executionGeneration, UUID executionId);

    /**
     * Reclaims expired leases and marks stale workers as {@code DEAD}.
     */
    List<ReapedLease> reapExpiredLeases(int reapBatchSize, int staleWorkerSeconds);

    int markStaleWorkersDead(int staleWorkerSeconds);
}
