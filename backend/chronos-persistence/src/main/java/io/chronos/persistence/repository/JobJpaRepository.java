package io.chronos.persistence.repository;

import io.chronos.domain.model.JobStatus;
import io.chronos.persistence.entity.JobEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface JobJpaRepository extends JpaRepository<JobEntity, UUID>, JpaSpecificationExecutor<JobEntity> {
    Optional<JobEntity> findByIdempotencyKey(String idempotencyKey);
    long countByStatus(JobStatus status);
    List<JobEntity> findByCreatedAtAfter(Instant after);
}
