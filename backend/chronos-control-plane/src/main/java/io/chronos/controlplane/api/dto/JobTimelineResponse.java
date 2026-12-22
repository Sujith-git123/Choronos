package io.chronos.controlplane.api.dto;

import io.chronos.domain.model.JobStatus;
import io.chronos.domain.model.SchedulerEventType;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record JobTimelineResponse(
        UUID jobId,
        JobStatus currentStatus,
        List<TimelineEventItem> events
) {
    public record TimelineEventItem(
            Long id,
            SchedulerEventType eventType,
            JobStatus fromStatus,
            JobStatus toStatus,
            String workerId,
            Long executionGeneration,
            String message,
            Instant createdAt
    ) {
    }
}
