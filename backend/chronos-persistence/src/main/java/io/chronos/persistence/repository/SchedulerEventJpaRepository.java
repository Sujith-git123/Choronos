package io.chronos.persistence.repository;

import io.chronos.persistence.entity.SchedulerEventEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface SchedulerEventJpaRepository extends JpaRepository<SchedulerEventEntity, Long> {
    List<SchedulerEventEntity> findByJobIdOrderByCreatedAtAscIdAsc(UUID jobId);
    List<SchedulerEventEntity> findByCreatedAtAfter(Instant after);
}
