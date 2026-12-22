package io.chronos.persistence.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import java.io.Serializable;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "job_dependencies")
public class JobDependencyEntity {

    @EmbeddedId
    private JobDependencyId id;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    public JobDependencyEntity() {
    }

    public JobDependencyEntity(UUID jobId, UUID dependsOnJobId, Instant createdAt) {
        this.id = new JobDependencyId(jobId, dependsOnJobId);
        this.createdAt = createdAt;
    }

    public JobDependencyId getId() { return id; }
    public void setId(JobDependencyId id) { this.id = id; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }

    @Embeddable
    public static class JobDependencyId implements Serializable {
        @Column(name = "job_id", nullable = false)
        private UUID jobId;

        @Column(name = "depends_on_job_id", nullable = false)
        private UUID dependsOnJobId;

        public JobDependencyId() {
        }

        public JobDependencyId(UUID jobId, UUID dependsOnJobId) {
            this.jobId = jobId;
            this.dependsOnJobId = dependsOnJobId;
        }

        public UUID getJobId() { return jobId; }
        public void setJobId(UUID jobId) { this.jobId = jobId; }
        public UUID getDependsOnJobId() { return dependsOnJobId; }
        public void setDependsOnJobId(UUID dependsOnJobId) { this.dependsOnJobId = dependsOnJobId; }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof JobDependencyId that)) return false;
            return Objects.equals(jobId, that.jobId) && Objects.equals(dependsOnJobId, that.dependsOnJobId);
        }

        @Override
        public int hashCode() {
            return Objects.hash(jobId, dependsOnJobId);
        }
    }
}
