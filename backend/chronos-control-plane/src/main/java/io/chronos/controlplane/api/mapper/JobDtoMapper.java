package io.chronos.controlplane.api.mapper;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import io.chronos.controlplane.api.dto.JobExecutionResponse;
import io.chronos.controlplane.api.dto.JobResponse;
import io.chronos.controlplane.api.dto.JobTimelineResponse;
import io.chronos.persistence.entity.JobEntity;
import io.chronos.persistence.entity.JobExecutionEntity;
import io.chronos.persistence.entity.SchedulerEventEntity;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
public class JobDtoMapper {
    private final ObjectMapper objectMapper;

    public JobDtoMapper(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public JobResponse toResponse(JobEntity entity) {
        return new JobResponse(
                entity.getId(),
                entity.getJobType(),
                entity.getPriority(),
                entity.getStatus(),
                parseJsonOrEmptyObject(entity.getPayload()),
                entity.getCreatedAt(),
                entity.getScheduledAt(),
                entity.getAvailableAt(),
                entity.getStartedAt(),
                entity.getCompletedAt(),
                entity.getRetryCount(),
                entity.getMaxRetries(),
                entity.getWorkerId(),
                entity.getExecutionGeneration(),
                entity.getExecutionTimeoutMs(),
                entity.getIdempotencyKey(),
                entity.getLastErrorCode(),
                entity.getLastErrorMessage()
        );
    }

    public JobExecutionResponse toExecutionResponse(JobExecutionEntity entity) {
        return new JobExecutionResponse(
                entity.getId(),
                entity.getJobId(),
                entity.getWorkerId(),
                entity.getExecutionGeneration(),
                entity.getAttemptNumber(),
                entity.getStatus(),
                entity.getStartedAt(),
                entity.getFinishedAt(),
                entity.getDurationMs(),
                entity.getResult() == null ? null : parseJsonOrEmptyObject(entity.getResult()),
                entity.getErrorClass(),
                entity.getErrorMessage(),
                entity.getRetryable(),
                entity.isFencedOut()
        );
    }

    public JobTimelineResponse toTimelineResponse(JobEntity job, List<SchedulerEventEntity> events) {
        List<JobTimelineResponse.TimelineEventItem> items = events.stream()
                .map(e -> new JobTimelineResponse.TimelineEventItem(
                        e.getId(),
                        e.getEventType(),
                        e.getFromStatus(),
                        e.getToStatus(),
                        e.getWorkerId(),
                        e.getExecutionGeneration(),
                        e.getMessage(),
                        e.getCreatedAt()
                ))
                .toList();
        return new JobTimelineResponse(job.getId(), job.getStatus(), items);
    }

    private JsonNode parseJsonOrEmptyObject(String json) {
        if (json == null || json.isBlank()) {
            return JsonNodeFactory.instance.objectNode();
        }
        try {
            return objectMapper.readTree(json);
        } catch (JsonProcessingException e) {
            return JsonNodeFactory.instance.objectNode();
        }
    }
}
