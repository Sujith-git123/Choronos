package io.chronos.persistence.repository;

import io.chronos.persistence.entity.JobExecutionEntity;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface JobExecutionJpaRepository extends JpaRepository<JobExecutionEntity, UUID> {
    Page<JobExecutionEntity> findByJobIdOrderByAttemptNumberDescStartedAtDesc(UUID jobId, Pageable pageable);
    Optional<JobExecutionEntity> findByJobIdAndExecutionGeneration(UUID jobId, long executionGeneration);
    List<JobExecutionEntity> findByFinishedAtAfter(Instant after);
}
