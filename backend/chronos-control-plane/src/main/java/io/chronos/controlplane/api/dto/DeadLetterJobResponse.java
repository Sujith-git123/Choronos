package io.chronos.controlplane.api.dto;

import com.fasterxml.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.UUID;

public record DeadLetterJobResponse(
        UUID id,
        UUID jobId,
        UUID finalExecutionId,
        String reasonCode,
        String failureReason,
        String lastErrorClass,
        int retryCount,
        Instant movedAt,
        Instant replayedAt,
        int replayCount,
        String replayedBy,
        JsonNode payloadSnapshot
) {
}
