package io.chronos.persistence.repository;

import io.chronos.persistence.entity.JobExecutionEntity;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface JobExecutionJpaRepository extends JpaRepository<JobExecutionEntity, UUID> {
    Page<JobExecutionEntity> findByJobIdOrderByAttemptNumberDescStartedAtDesc(UUID jobId, Pageable pageable);
    Optional<JobExecutionEntity> findByJobIdAndExecutionGeneration(UUID jobId, long executionGeneration);
    List<JobExecutionEntity> findByFinishedAtAfter(Instant after);

    @Query("""
            SELECT e.durationMs FROM JobExecutionEntity e
            JOIN JobEntity j ON j.id = e.jobId
            WHERE e.finishedAt > :after
              AND e.durationMs IS NOT NULL
              AND (:jobType IS NULL OR j.jobType = :jobType)
            ORDER BY e.durationMs ASC
            """)
    List<Long> findSortedDurationsAfter(@Param("after") Instant after, @Param("jobType") String jobType);
}
