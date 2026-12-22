package io.chronos.persistence.mapper;

import io.chronos.domain.model.Job;
import io.chronos.domain.model.JobExecution;
import io.chronos.domain.model.SchedulerEvent;
import io.chronos.persistence.entity.JobEntity;
import io.chronos.persistence.entity.JobExecutionEntity;
import io.chronos.persistence.entity.SchedulerEventEntity;

import java.time.Duration;

/**
 * Explicit boundary mapper between JPA entities and pure domain records.
 */
public final class JobPersistenceMapper {

    private JobPersistenceMapper() {
    }

    public static Job toDomain(JobEntity entity) {
        return Job.builder()
                .id(entity.getId())
                .jobType(entity.getJobType())
                .payloadJson(entity.getPayload())
                .priority(entity.getPriority())
                .status(entity.getStatus())
                .createdAt(entity.getCreatedAt())
                .updatedAt(entity.getUpdatedAt())
                .scheduledAt(entity.getScheduledAt())
                .availableAt(entity.getAvailableAt())
                .startedAt(entity.getStartedAt())
                .completedAt(entity.getCompletedAt())
                .retryCount(entity.getRetryCount())
                .maxRetries(entity.getMaxRetries())
                .workerId(entity.getWorkerId())
                .executionTimeout(Duration.ofMillis(entity.getExecutionTimeoutMs()))
                .idempotencyKey(entity.getIdempotencyKey())
                .requestHash(entity.getRequestHash())
                .executionGeneration(entity.getExecutionGeneration())
                .leaseExpiresAt(entity.getLeaseExpiresAt())
                .lastHeartbeatAt(entity.getLastHeartbeatAt())
                .cancelRequestedAt(entity.getCancelRequestedAt())
                .lastErrorCode(entity.getLastErrorCode())
                .lastErrorMessage(entity.getLastErrorMessage())
                .version(entity.getVersion())
                .build();
    }

    public static JobEntity toEntity(Job job) {
        JobEntity entity = new JobEntity();
        entity.setId(job.id());
        entity.setJobType(job.jobType());
        entity.setPayload(job.payloadJson());
        entity.setPriority(job.priority());
        entity.setStatus(job.status());
        entity.setCreatedAt(job.createdAt());
        entity.setUpdatedAt(job.updatedAt());
        entity.setScheduledAt(job.scheduledAt());
        entity.setAvailableAt(job.availableAt());
        entity.setStartedAt(job.startedAt());
        entity.setCompletedAt(job.completedAt());
        entity.setRetryCount(job.retryCount());
        entity.setMaxRetries(job.maxRetries());
        entity.setWorkerId(job.workerId());
        entity.setExecutionTimeoutMs(job.executionTimeout().toMillis());
        entity.setIdempotencyKey(job.idempotencyKey());
        entity.setRequestHash(job.requestHash());
        entity.setExecutionGeneration(job.executionGeneration());
        entity.setLeaseExpiresAt(job.leaseExpiresAt());
        entity.setLastHeartbeatAt(job.lastHeartbeatAt());
        entity.setCancelRequestedAt(job.cancelRequestedAt());
        entity.setLastErrorCode(job.lastErrorCode());
        entity.setLastErrorMessage(job.lastErrorMessage());
        entity.setVersion(job.version());
        return entity;
    }

    public static JobExecution toDomain(JobExecutionEntity entity) {
        return new JobExecution(
                entity.getId(),
                entity.getJobId(),
                entity.getWorkerId(),
                entity.getExecutionGeneration(),
                entity.getAttemptNumber(),
                entity.getStatus(),
                entity.getStartedAt(),
                entity.getFinishedAt(),
                entity.getDurationMs(),
                entity.getResult(),
                entity.getErrorClass(),
                entity.getErrorMessage(),
                entity.getErrorStacktrace(),
                entity.getRetryable(),
                entity.isFencedOut()
        );
    }

    public static SchedulerEvent toDomain(SchedulerEventEntity entity) {
        return new SchedulerEvent(
                entity.getId(),
                entity.getJobId(),
                entity.getWorkerId(),
                entity.getEventType(),
                entity.getFromStatus(),
                entity.getToStatus(),
                entity.getExecutionGeneration(),
                entity.getMessage(),
                entity.getDetails(),
                entity.getCreatedAt()
        );
    }
}
