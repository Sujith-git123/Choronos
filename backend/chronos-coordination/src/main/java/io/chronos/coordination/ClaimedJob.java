package io.chronos.coordination;

import io.chronos.domain.model.JobPriority;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

/**
 * Snapshot of a job successfully claimed by a worker with its new monotonic fencing token.
 */
public record ClaimedJob(
        UUID jobId,
        UUID executionId,
        String jobType,
        String payloadJson,
        JobPriority priority,
        Instant availableAt,
        int retryCount,
        int maxRetries,
        Duration executionTimeout,
        String idempotencyKey,
        long executionGeneration,
        int attemptNumber,
        String workerId,
        Instant leaseExpiresAt
) {
}
