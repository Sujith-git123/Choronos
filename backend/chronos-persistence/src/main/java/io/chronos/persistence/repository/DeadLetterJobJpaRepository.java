package io.chronos.persistence.repository;

import io.chronos.persistence.entity.DeadLetterJobEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

import java.util.Optional;
import java.util.UUID;

public interface DeadLetterJobJpaRepository
        extends JpaRepository<DeadLetterJobEntity, UUID>, JpaSpecificationExecutor<DeadLetterJobEntity> {
    Optional<DeadLetterJobEntity> findByJobId(UUID jobId);
}
