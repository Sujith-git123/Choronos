package io.chronos.persistence.repository;

import io.chronos.persistence.entity.WorkerHeartbeatEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.List;

public interface WorkerHeartbeatJpaRepository extends JpaRepository<WorkerHeartbeatEntity, Long> {
    List<WorkerHeartbeatEntity> findByWorkerIdAndRecordedAtAfterOrderByRecordedAtAsc(String workerId, Instant after);
}
