package io.chronos.controlplane.api.dto;

import com.fasterxml.jackson.databind.JsonNode;
import io.chronos.domain.model.JobPriority;
import io.chronos.domain.model.JobStatus;

import java.time.Instant;
import java.util.UUID;

public record JobResponse(
        UUID jobId,
        String jobType,
        JobPriority priority,
        JobStatus status,
        JsonNode payload,
        Instant createdAt,
        Instant scheduledAt,
        Instant availableAt,
        Instant startedAt,
        Instant completedAt,
        int retryCount,
        int maxRetries,
        String workerId,
        long executionGeneration,
        long executionTimeoutMs,
        String idempotencyKey,
        String lastErrorCode,
        String lastErrorMessage
) {
}
