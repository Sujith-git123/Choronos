package io.chronos.domain.model;

import java.time.Instant;
import java.util.UUID;

/**
 * Audit timeline record emitted for job and worker lifecycle transitions.
 */
public record SchedulerEvent(
        Long id,
        UUID jobId,
        String workerId,
        SchedulerEventType eventType,
        JobStatus fromStatus,
        JobStatus toStatus,
        Long executionGeneration,
        String message,
        String detailsJson,
        Instant createdAt
) {
}
