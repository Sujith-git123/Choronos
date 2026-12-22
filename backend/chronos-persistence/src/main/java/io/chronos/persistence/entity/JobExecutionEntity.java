package io.chronos.persistence.entity;

import io.chronos.domain.model.JobExecutionStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(
        name = "job_executions",
        uniqueConstraints = @UniqueConstraint(name = "uq_job_executions_job_gen", columnNames = {"job_id", "execution_generation"})
)
public class JobExecutionEntity {

    @Id
    private UUID id;

    @Column(name = "job_id", nullable = false)
    private UUID jobId;

    @Column(name = "worker_id", nullable = false, length = 128)
    private String workerId;

    @Column(name = "execution_generation", nullable = false)
    private long executionGeneration;

    @Column(name = "attempt_number", nullable = false)
    private int attemptNumber;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 24)
    private JobExecutionStatus status;

    @Column(name = "started_at", nullable = false)
    private Instant startedAt;

    @Column(name = "finished_at")
    private Instant finishedAt;

    @Column(name = "duration_ms")
    private Long durationMs;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "result")
    private String result;

    @Column(name = "error_class", length = 255)
    private String errorClass;

    @Column(name = "error_message")
    private String errorMessage;

    @Column(name = "error_stacktrace")
    private String errorStacktrace;

    @Column(name = "retryable")
    private Boolean retryable;

    @Column(name = "fenced_out", nullable = false)
    private boolean fencedOut;

    public UUID getId() { return id; }
    public void setId(UUID id) { this.id = id; }
    public UUID getJobId() { return jobId; }
    public void setJobId(UUID jobId) { this.jobId = jobId; }
    public String getWorkerId() { return workerId; }
    public void setWorkerId(String workerId) { this.workerId = workerId; }
    public long getExecutionGeneration() { return executionGeneration; }
    public void setExecutionGeneration(long executionGeneration) { this.executionGeneration = executionGeneration; }
    public int getAttemptNumber() { return attemptNumber; }
    public void setAttemptNumber(int attemptNumber) { this.attemptNumber = attemptNumber; }
    public JobExecutionStatus getStatus() { return status; }
    public void setStatus(JobExecutionStatus status) { this.status = status; }
    public Instant getStartedAt() { return startedAt; }
    public void setStartedAt(Instant startedAt) { this.startedAt = startedAt; }
    public Instant getFinishedAt() { return finishedAt; }
    public void setFinishedAt(Instant finishedAt) { this.finishedAt = finishedAt; }
    public Long getDurationMs() { return durationMs; }
    public void setDurationMs(Long durationMs) { this.durationMs = durationMs; }
    public String getResult() { return result; }
    public void setResult(String result) { this.result = result; }
    public String getErrorClass() { return errorClass; }
    public void setErrorClass(String errorClass) { this.errorClass = errorClass; }
    public String getErrorMessage() { return errorMessage; }
    public void setErrorMessage(String errorMessage) { this.errorMessage = errorMessage; }
    public String getErrorStacktrace() { return errorStacktrace; }
    public void setErrorStacktrace(String errorStacktrace) { this.errorStacktrace = errorStacktrace; }
    public Boolean getRetryable() { return retryable; }
    public void setRetryable(Boolean retryable) { this.retryable = retryable; }
    public boolean isFencedOut() { return fencedOut; }
    public void setFencedOut(boolean fencedOut) { this.fencedOut = fencedOut; }
}
