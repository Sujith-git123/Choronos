package io.chronos.persistence.entity;

import io.chronos.domain.model.JobStatus;
import io.chronos.domain.model.SchedulerEventType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "scheduler_events")
public class SchedulerEventEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "job_id")
    private UUID jobId;

    @Column(name = "worker_id", length = 128)
    private String workerId;

    @Enumerated(EnumType.STRING)
    @Column(name = "event_type", nullable = false, length = 48)
    private SchedulerEventType eventType;

    @Enumerated(EnumType.STRING)
    @Column(name = "from_status", length = 24)
    private JobStatus fromStatus;

    @Enumerated(EnumType.STRING)
    @Column(name = "to_status", length = 24)
    private JobStatus toStatus;

    @Column(name = "execution_generation")
    private Long executionGeneration;

    @Column(name = "message", nullable = false)
    private String message;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "details", nullable = false)
    private String details;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public UUID getJobId() { return jobId; }
    public void setJobId(UUID jobId) { this.jobId = jobId; }
    public String getWorkerId() { return workerId; }
    public void setWorkerId(String workerId) { this.workerId = workerId; }
    public SchedulerEventType getEventType() { return eventType; }
    public void setEventType(SchedulerEventType eventType) { this.eventType = eventType; }
    public JobStatus getFromStatus() { return fromStatus; }
    public void setFromStatus(JobStatus fromStatus) { this.fromStatus = fromStatus; }
    public JobStatus getToStatus() { return toStatus; }
    public void setToStatus(JobStatus toStatus) { this.toStatus = toStatus; }
    public Long getExecutionGeneration() { return executionGeneration; }
    public void setExecutionGeneration(Long executionGeneration) { this.executionGeneration = executionGeneration; }
    public String getMessage() { return message; }
    public void setMessage(String message) { this.message = message; }
    public String getDetails() { return details; }
    public void setDetails(String details) { this.details = details; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
}
