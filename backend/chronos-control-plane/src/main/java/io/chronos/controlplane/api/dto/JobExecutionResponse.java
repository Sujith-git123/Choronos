package io.chronos.controlplane.api.dto;

import com.fasterxml.jackson.databind.JsonNode;
import io.chronos.domain.model.JobExecutionStatus;

import java.time.Instant;
import java.util.UUID;

public record JobExecutionResponse(
        UUID id,
        UUID jobId,
        String workerId,
        long executionGeneration,
        int attemptNumber,
        JobExecutionStatus status,
        Instant startedAt,
        Instant finishedAt,
        Long durationMs,
        JsonNode result,
        String errorClass,
        String errorMessage,
        Boolean retryable,
        boolean fencedOut
) {
}
