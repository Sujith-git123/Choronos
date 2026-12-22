package io.chronos.persistence.repository;

import io.chronos.persistence.entity.WorkerEntity;
import org.springframework.data.jpa.repository.JpaRepository;

public interface WorkerJpaRepository extends JpaRepository<WorkerEntity, String> {
}
