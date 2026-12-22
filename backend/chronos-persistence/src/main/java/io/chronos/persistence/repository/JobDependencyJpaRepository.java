package io.chronos.persistence.repository;

import io.chronos.persistence.entity.JobDependencyEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface JobDependencyJpaRepository extends JpaRepository<JobDependencyEntity, JobDependencyEntity.JobDependencyId> {
    List<JobDependencyEntity> findByIdJobId(UUID jobId);
}
