package io.chronos.controlplane.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import io.chronos.controlplane.api.dto.DeadLetterJobResponse;
import io.chronos.controlplane.api.dto.JobResponse;
import io.chronos.domain.exception.JobNotFoundException;
import io.chronos.persistence.entity.DeadLetterJobEntity;
import io.chronos.persistence.repository.DeadLetterJobJpaRepository;
import jakarta.persistence.criteria.Predicate;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Service
public class DeadLetterService {
    private final DeadLetterJobJpaRepository dlqRepository;
    private final JobManagementService jobManagementService;
    private final ObjectMapper objectMapper;

    public DeadLetterService(
            DeadLetterJobJpaRepository dlqRepository,
            JobManagementService jobManagementService,
            ObjectMapper objectMapper
    ) {
        this.dlqRepository = dlqRepository;
        this.jobManagementService = jobManagementService;
        this.objectMapper = objectMapper;
    }

    @Transactional(readOnly = true)
    public Page<DeadLetterJobResponse> list(String reasonCode, Boolean replayed, Pageable pageable) {
        Specification<DeadLetterJobEntity> spec = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (reasonCode != null && !reasonCode.isBlank()) {
                predicates.add(cb.equal(root.get("reasonCode"), reasonCode));
            }
            if (replayed != null) {
                predicates.add(replayed ? cb.isNotNull(root.get("replayedAt")) : cb.isNull(root.get("replayedAt")));
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };
        return dlqRepository.findAll(spec, pageable).map(this::toResponse);
    }

    @Transactional(readOnly = true)
    public DeadLetterJobResponse getByJobId(UUID jobId) {
        DeadLetterJobEntity entity = dlqRepository.findByJobId(jobId)
                .orElseThrow(() -> new JobNotFoundException(jobId));
        return toResponse(entity);
    }

    @Transactional
    public JobResponse replay(UUID jobId) {
        // Ensure DLQ entry exists before delegating to the state-machine-guarded retry
        dlqRepository.findByJobId(jobId).orElseThrow(() -> new JobNotFoundException(jobId));
        return jobManagementService.retryJob(jobId);
    }

    private DeadLetterJobResponse toResponse(DeadLetterJobEntity entity) {
        JsonNode snapshot;
        try {
            snapshot = objectMapper.readTree(entity.getPayloadSnapshot() == null ? "{}" : entity.getPayloadSnapshot());
        } catch (JsonProcessingException e) {
            snapshot = JsonNodeFactory.instance.objectNode();
        }
        return new DeadLetterJobResponse(
                entity.getId(),
                entity.getJobId(),
                entity.getFinalExecutionId(),
                entity.getReasonCode(),
                entity.getFailureReason(),
                entity.getLastErrorClass(),
                entity.getRetryCount(),
                entity.getMovedAt(),
                entity.getReplayedAt(),
                entity.getReplayCount(),
                entity.getReplayedBy(),
                snapshot
        );
    }
}
