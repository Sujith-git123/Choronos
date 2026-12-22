package io.chronos.domain.model;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Core domain aggregate representing a schedulable unit of work in Chronos.
 * Immutable snapshot; state transitions return updated instances via {@link #withTransition}.
 */
public record Job(
        UUID id,
        String jobType,
        String payloadJson,
        JobPriority priority,
        JobStatus status,
        Instant createdAt,
        Instant updatedAt,
        Instant scheduledAt,
        Instant availableAt,
        Instant startedAt,
        Instant completedAt,
        int retryCount,
        int maxRetries,
        String workerId,
        Duration executionTimeout,
        String idempotencyKey,
        String requestHash,
        long executionGeneration,
        Instant leaseExpiresAt,
        Instant lastHeartbeatAt,
        Instant cancelRequestedAt,
        String lastErrorCode,
        String lastErrorMessage,
        long version
) {
    public Job {
        Objects.requireNonNull(id, "id must not be null");
        if (jobType == null || jobType.isBlank()) {
            throw new IllegalArgumentException("jobType must not be blank");
        }
        payloadJson = (payloadJson == null || payloadJson.isBlank()) ? "{}" : payloadJson;
        Objects.requireNonNull(priority, "priority must not be null");
        Objects.requireNonNull(status, "status must not be null");
        Objects.requireNonNull(createdAt, "createdAt must not be null");
        Objects.requireNonNull(updatedAt, "updatedAt must not be null");
        Objects.requireNonNull(scheduledAt, "scheduledAt must not be null");
        Objects.requireNonNull(availableAt, "availableAt must not be null");
        if (retryCount < 0) {
            throw new IllegalArgumentException("retryCount must be >= 0");
        }
        if (maxRetries < 0) {
            throw new IllegalArgumentException("maxRetries must be >= 0");
        }
        Objects.requireNonNull(executionTimeout, "executionTimeout must not be null");
        if (executionTimeout.isZero() || executionTimeout.isNegative()) {
            throw new IllegalArgumentException("executionTimeout must be positive");
        }
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new IllegalArgumentException("idempotencyKey must not be blank");
        }
        if (requestHash == null || requestHash.isBlank()) {
            throw new IllegalArgumentException("requestHash must not be blank");
        }
        if (executionGeneration < 0) {
            throw new IllegalArgumentException("executionGeneration must be >= 0");
        }
    }

    public boolean canRetry() {
        return retryCount < maxRetries;
    }

    public Builder toBuilder() {
        return new Builder(this);
    }

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {
        private UUID id;
        private String jobType;
        private String payloadJson = "{}";
        private JobPriority priority = JobPriority.MEDIUM;
        private JobStatus status = JobStatus.CREATED;
        private Instant createdAt;
        private Instant updatedAt;
        private Instant scheduledAt;
        private Instant availableAt;
        private Instant startedAt;
        private Instant completedAt;
        private int retryCount;
        private int maxRetries = 3;
        private String workerId;
        private Duration executionTimeout = Duration.ofSeconds(30);
        private String idempotencyKey;
        private String requestHash;
        private long executionGeneration;
        private Instant leaseExpiresAt;
        private Instant lastHeartbeatAt;
        private Instant cancelRequestedAt;
        private String lastErrorCode;
        private String lastErrorMessage;
        private long version;

        private Builder() {
        }

        private Builder(Job job) {
            this.id = job.id;
            this.jobType = job.jobType;
            this.payloadJson = job.payloadJson;
            this.priority = job.priority;
            this.status = job.status;
            this.createdAt = job.createdAt;
            this.updatedAt = job.updatedAt;
            this.scheduledAt = job.scheduledAt;
            this.availableAt = job.availableAt;
            this.startedAt = job.startedAt;
            this.completedAt = job.completedAt;
            this.retryCount = job.retryCount;
            this.maxRetries = job.maxRetries;
            this.workerId = job.workerId;
            this.executionTimeout = job.executionTimeout;
            this.idempotencyKey = job.idempotencyKey;
            this.requestHash = job.requestHash;
            this.executionGeneration = job.executionGeneration;
            this.leaseExpiresAt = job.leaseExpiresAt;
            this.lastHeartbeatAt = job.lastHeartbeatAt;
            this.cancelRequestedAt = job.cancelRequestedAt;
            this.lastErrorCode = job.lastErrorCode;
            this.lastErrorMessage = job.lastErrorMessage;
            this.version = job.version;
        }

        public Builder id(UUID id) { this.id = id; return this; }
        public Builder jobType(String jobType) { this.jobType = jobType; return this; }
        public Builder payloadJson(String payloadJson) { this.payloadJson = payloadJson; return this; }
        public Builder priority(JobPriority priority) { this.priority = priority; return this; }
        public Builder status(JobStatus status) { this.status = status; return this; }
        public Builder createdAt(Instant createdAt) { this.createdAt = createdAt; return this; }
        public Builder updatedAt(Instant updatedAt) { this.updatedAt = updatedAt; return this; }
        public Builder scheduledAt(Instant scheduledAt) { this.scheduledAt = scheduledAt; return this; }
        public Builder availableAt(Instant availableAt) { this.availableAt = availableAt; return this; }
        public Builder startedAt(Instant startedAt) { this.startedAt = startedAt; return this; }
        public Builder completedAt(Instant completedAt) { this.completedAt = completedAt; return this; }
        public Builder retryCount(int retryCount) { this.retryCount = retryCount; return this; }
        public Builder maxRetries(int maxRetries) { this.maxRetries = maxRetries; return this; }
        public Builder workerId(String workerId) { this.workerId = workerId; return this; }
        public Builder executionTimeout(Duration executionTimeout) { this.executionTimeout = executionTimeout; return this; }
        public Builder idempotencyKey(String idempotencyKey) { this.idempotencyKey = idempotencyKey; return this; }
        public Builder requestHash(String requestHash) { this.requestHash = requestHash; return this; }
        public Builder executionGeneration(long executionGeneration) { this.executionGeneration = executionGeneration; return this; }
        public Builder leaseExpiresAt(Instant leaseExpiresAt) { this.leaseExpiresAt = leaseExpiresAt; return this; }
        public Builder lastHeartbeatAt(Instant lastHeartbeatAt) { this.lastHeartbeatAt = lastHeartbeatAt; return this; }
        public Builder cancelRequestedAt(Instant cancelRequestedAt) { this.cancelRequestedAt = cancelRequestedAt; return this; }
        public Builder lastErrorCode(String lastErrorCode) { this.lastErrorCode = lastErrorCode; return this; }
        public Builder lastErrorMessage(String lastErrorMessage) { this.lastErrorMessage = lastErrorMessage; return this; }
        public Builder version(long version) { this.version = version; return this; }

        public Job build() {
            return new Job(
                    id, jobType, payloadJson, priority, status,
                    createdAt, updatedAt, scheduledAt, availableAt, startedAt, completedAt,
                    retryCount, maxRetries, workerId, executionTimeout, idempotencyKey,
                    requestHash, executionGeneration, leaseExpiresAt, lastHeartbeatAt,
                    cancelRequestedAt, lastErrorCode, lastErrorMessage, version
            );
        }
    }
}
