package io.chronos.controlplane.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import io.chronos.controlplane.api.dto.JobExecutionResponse;
import io.chronos.controlplane.api.dto.JobResponse;
import io.chronos.controlplane.api.dto.JobTimelineResponse;
import io.chronos.controlplane.api.dto.SubmitJobRequest;
import io.chronos.controlplane.api.mapper.JobDtoMapper;
import io.chronos.controlplane.config.ChronosProperties;
import io.chronos.coordination.wakeup.JobWakeupNotifier;
import io.chronos.domain.exception.CyclicDependencyException;
import io.chronos.domain.exception.IdempotencyConflictException;
import io.chronos.domain.exception.JobNotFoundException;
import io.chronos.domain.exception.UnsupportedJobTypeException;
import io.chronos.domain.model.JobPriority;
import io.chronos.domain.model.JobStatus;
import io.chronos.domain.model.SchedulerEventType;
import io.chronos.domain.policy.JobStateMachine;
import io.chronos.persistence.entity.JobDependencyEntity;
import io.chronos.persistence.entity.JobEntity;
import io.chronos.persistence.entity.SchedulerEventEntity;
import io.chronos.persistence.repository.DeadLetterJobJpaRepository;
import io.chronos.persistence.repository.JobDependencyJpaRepository;
import io.chronos.persistence.repository.JobExecutionJpaRepository;
import io.chronos.persistence.repository.JobJpaRepository;
import io.chronos.persistence.repository.SchedulerEventJpaRepository;
import jakarta.persistence.criteria.Predicate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Service
public class JobManagementService {
    private static final Logger log = LoggerFactory.getLogger(JobManagementService.class);

    private final JobJpaRepository jobRepository;
    private final JobExecutionJpaRepository executionRepository;
    private final SchedulerEventJpaRepository eventRepository;
    private final JobDependencyJpaRepository dependencyRepository;
    private final DeadLetterJobJpaRepository deadLetterRepository;
    private final JobDtoMapper dtoMapper;
    private final ChronosProperties properties;
    private final JobWakeupNotifier wakeupNotifier;
    private final ObjectMapper canonicalMapper;
    private final Clock clock;

    public JobManagementService(
            JobJpaRepository jobRepository,
            JobExecutionJpaRepository executionRepository,
            SchedulerEventJpaRepository eventRepository,
            JobDependencyJpaRepository dependencyRepository,
            DeadLetterJobJpaRepository deadLetterRepository,
            JobDtoMapper dtoMapper,
            ChronosProperties properties,
            JobWakeupNotifier wakeupNotifier,
            ObjectMapper objectMapper,
            Clock clock
    ) {
        this.jobRepository = jobRepository;
        this.executionRepository = executionRepository;
        this.eventRepository = eventRepository;
        this.dependencyRepository = dependencyRepository;
        this.deadLetterRepository = deadLetterRepository;
        this.dtoMapper = dtoMapper;
        this.properties = properties;
        this.wakeupNotifier = wakeupNotifier;
        this.canonicalMapper = objectMapper.copy().configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true);
        this.clock = clock;
    }

    public record SubmissionResult(JobResponse job, boolean created) {
    }

    public record CancellationResult(JobResponse job, boolean immediate) {
    }

    @Transactional
    public SubmissionResult submitJob(SubmitJobRequest request, String headerIdempotencyKey) {
        if (!properties.allowedJobTypes().contains(request.jobType())) {
            throw new UnsupportedJobTypeException(request.jobType());
        }

        String payloadJson = normalizeAndValidatePayload(request.payload());
        JobPriority priority = request.priority() != null ? request.priority() : JobPriority.MEDIUM;
        int maxRetries = request.maxRetries() != null ? request.maxRetries() : 3;
        long timeoutMs = request.executionTimeoutMs() != null ? request.executionTimeoutMs() : 30_000L;
        Instant now = clock.instant();
        Instant scheduledAt = request.scheduledAt() != null ? request.scheduledAt() : now;

        String idempotencyKey = resolveIdempotencyKey(headerIdempotencyKey, request.idempotencyKey());
        String requestHash = computeRequestHash(
                request.jobType(), payloadJson, priority, maxRetries, timeoutMs,
                request.scheduledAt(),
                request.dependsOnJobIds() == null ? List.of() : request.dependsOnJobIds()
        );

        Optional<JobEntity> existingOpt = jobRepository.findByIdempotencyKey(idempotencyKey);
        if (existingOpt.isPresent()) {
            JobEntity existing = existingOpt.get();
            if (!existing.getRequestHash().trim().equals(requestHash)) {
                throw new IdempotencyConflictException(idempotencyKey);
            }
            log.info("Idempotent duplicate submission ignored for key={} jobId={}", idempotencyKey, existing.getId());
            return new SubmissionResult(dtoMapper.toResponse(existing), false);
        }

        List<UUID> dependencies = request.dependsOnJobIds() == null ? List.of() : List.copyOf(new HashSet<>(request.dependsOnJobIds()));
        for (UUID depId : dependencies) {
            if (!jobRepository.existsById(depId)) {
                throw new JobNotFoundException(depId);
            }
        }

        UUID jobId = UUID.randomUUID();
        ensureNoDependencyCycle(jobId, dependencies);

        // Explicitly walk CREATED -> QUEUED through the authoritative state machine
        JobStateMachine.validateTransition(JobStatus.CREATED, JobStatus.QUEUED);

        JobEntity entity = new JobEntity();
        entity.setId(jobId);
        entity.setJobType(request.jobType());
        entity.setPayload(payloadJson);
        entity.setPriority(priority);
        entity.setStatus(JobStatus.QUEUED);
        entity.setCreatedAt(now);
        entity.setUpdatedAt(now);
        entity.setScheduledAt(scheduledAt);
        entity.setAvailableAt(scheduledAt);
        entity.setRetryCount(0);
        entity.setMaxRetries(maxRetries);
        entity.setExecutionTimeoutMs(timeoutMs);
        entity.setIdempotencyKey(idempotencyKey);
        entity.setRequestHash(requestHash);
        entity.setExecutionGeneration(0L);

        JobEntity saved = jobRepository.save(entity);

        for (UUID depId : dependencies) {
            dependencyRepository.save(new JobDependencyEntity(jobId, depId, now));
        }

        recordEvent(jobId, null, SchedulerEventType.JOB_SUBMITTED, null, JobStatus.CREATED, 0L,
                "Job submitted with priority " + priority, now);
        recordEvent(jobId, null, SchedulerEventType.JOB_QUEUED, JobStatus.CREATED, JobStatus.QUEUED, 0L,
                "Job queued for execution (availableAt=" + scheduledAt + ")", now);

        log.info("Submitted jobId={} type={} priority={} scheduledAt={}", jobId, request.jobType(), priority, scheduledAt);
        notifyAfterCommit();
        return new SubmissionResult(dtoMapper.toResponse(saved), true);
    }

    @Transactional(readOnly = true)
    public JobResponse getJob(UUID jobId) {
        return dtoMapper.toResponse(findRequired(jobId));
    }

    @Transactional(readOnly = true)
    public Page<JobResponse> listJobs(
            List<JobStatus> statuses,
            JobPriority priority,
            String jobType,
            String workerId,
            Pageable pageable
    ) {
        Specification<JobEntity> spec = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (statuses != null && !statuses.isEmpty()) {
                predicates.add(root.get("status").in(statuses));
            }
            if (priority != null) {
                predicates.add(cb.equal(root.get("priority"), priority));
            }
            if (jobType != null && !jobType.isBlank()) {
                predicates.add(cb.equal(root.get("jobType"), jobType));
            }
            if (workerId != null && !workerId.isBlank()) {
                predicates.add(cb.equal(root.get("workerId"), workerId));
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };
        return jobRepository.findAll(spec, pageable).map(dtoMapper::toResponse);
    }

    @Transactional(readOnly = true)
    public JobTimelineResponse getTimeline(UUID jobId) {
        JobEntity job = findRequired(jobId);
        List<SchedulerEventEntity> events = eventRepository.findByJobIdOrderByCreatedAtAscIdAsc(jobId);
        return dtoMapper.toTimelineResponse(job, events);
    }

    @Transactional(readOnly = true)
    public Page<JobExecutionResponse> listExecutions(UUID jobId, Pageable pageable) {
        findRequired(jobId);
        return executionRepository.findByJobIdOrderByAttemptNumberDescStartedAtDesc(jobId, pageable)
                .map(dtoMapper::toExecutionResponse);
    }

    @Transactional
    public CancellationResult cancelJob(UUID jobId) {
        JobEntity job = findRequired(jobId);
        JobStatus previous = job.getStatus();
        Instant now = clock.instant();

        if (previous == JobStatus.CANCEL_REQUESTED) {
            log.info("Cancellation already requested for running jobId={} workerId={}", jobId, job.getWorkerId());
            return new CancellationResult(dtoMapper.toResponse(job), false);
        }

        if (previous == JobStatus.RUNNING) {
            JobStateMachine.validateTransition(previous, JobStatus.CANCEL_REQUESTED);
            job.setStatus(JobStatus.CANCEL_REQUESTED);
            job.setCancelRequestedAt(now);
            job.setUpdatedAt(now);
            JobEntity saved = jobRepository.save(job);
            recordEvent(jobId, job.getWorkerId(), SchedulerEventType.JOB_CANCEL_REQUESTED,
                    previous, JobStatus.CANCEL_REQUESTED, job.getExecutionGeneration(),
                    "Cancellation requested for running job", now);
            log.info("Cancellation requested for running jobId={} workerId={}", jobId, job.getWorkerId());
            return new CancellationResult(dtoMapper.toResponse(saved), false);
        }

        JobStateMachine.validateTransition(previous, JobStatus.CANCELLED);
        job.setStatus(JobStatus.CANCELLED);
        job.setCompletedAt(now);
        job.setUpdatedAt(now);
        job.setWorkerId(null);
        job.setLeaseExpiresAt(null);
        JobEntity saved = jobRepository.save(job);
        recordEvent(jobId, null, SchedulerEventType.JOB_CANCELLED,
                previous, JobStatus.CANCELLED, job.getExecutionGeneration(),
                "Job cancelled before completion", now);
        log.info("Cancelled jobId={} from status={}", jobId, previous);
        return new CancellationResult(dtoMapper.toResponse(saved), true);
    }

    @Transactional
    public JobResponse retryJob(UUID jobId) {
        JobEntity job = findRequired(jobId);
        JobStatus previous = job.getStatus();
        JobStateMachine.validateTransition(previous, JobStatus.QUEUED);
        Instant now = clock.instant();

        job.setStatus(JobStatus.QUEUED);
        job.setRetryCount(0);
        job.setAvailableAt(now);
        job.setStartedAt(null);
        job.setCompletedAt(null);
        job.setCancelRequestedAt(null);
        job.setWorkerId(null);
        job.setLeaseExpiresAt(null);
        job.setLastErrorCode(null);
        job.setLastErrorMessage(null);
        job.setUpdatedAt(now);

        JobEntity saved = jobRepository.save(job);

        if (previous == JobStatus.DEAD_LETTER) {
            deadLetterRepository.findByJobId(jobId).ifPresent(dlq -> {
                dlq.setReplayedAt(now);
                dlq.setReplayCount(dlq.getReplayCount() + 1);
                dlq.setReplayedBy("api-operator");
                deadLetterRepository.save(dlq);
            });
        }

        recordEvent(jobId, null,
                previous == JobStatus.DEAD_LETTER ? SchedulerEventType.JOB_REPLAYED : SchedulerEventType.MANUAL_RETRY_REQUESTED,
                previous, JobStatus.QUEUED, job.getExecutionGeneration(),
                "Job manually re-queued from " + previous, now);
        log.info("Manually retried jobId={} from status={}", jobId, previous);
        notifyAfterCommit();
        return dtoMapper.toResponse(saved);
    }

    private void notifyAfterCommit() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    wakeupNotifier.notifyJobsAvailable();
                }
            });
        } else {
            wakeupNotifier.notifyJobsAvailable();
        }
    }

    private JobEntity findRequired(UUID jobId) {
        return jobRepository.findById(jobId).orElseThrow(() -> new JobNotFoundException(jobId));
    }

    private void ensureNoDependencyCycle(UUID newJobId, List<UUID> directDependencies) {
        Set<UUID> visited = new HashSet<>();
        Deque<UUID> stack = new ArrayDeque<>(directDependencies);
        while (!stack.isEmpty()) {
            UUID current = stack.pop();
            if (current.equals(newJobId)) {
                throw new CyclicDependencyException("Dependency cycle detected involving job " + newJobId);
            }
            if (visited.add(current)) {
                for (JobDependencyEntity edge : dependencyRepository.findByIdJobId(current)) {
                    stack.push(edge.getId().getDependsOnJobId());
                }
            }
        }
    }

    private String normalizeAndValidatePayload(JsonNode payload) {
        String json;
        try {
            json = payload == null || payload.isNull() ? "{}" : canonicalMapper.writeValueAsString(payload);
            JsonNode parsed = canonicalMapper.readTree(json);
            if (!parsed.isObject()) {
                throw new IllegalArgumentException("payload must be a JSON object");
            }
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Malformed JSON payload", e);
        }
        int bytes = json.getBytes(StandardCharsets.UTF_8).length;
        if (bytes > properties.maxPayloadBytes()) {
            throw new IllegalArgumentException(
                    "Payload size %d bytes exceeds limit of %d bytes".formatted(bytes, properties.maxPayloadBytes()));
        }
        return json;
    }

    private String resolveIdempotencyKey(String headerKey, String bodyKey) {
        if (headerKey != null && !headerKey.isBlank()) {
            return headerKey.trim();
        }
        if (bodyKey != null && !bodyKey.isBlank()) {
            return bodyKey.trim();
        }
        return UUID.randomUUID().toString();
    }

    private String computeRequestHash(
            String jobType,
            String canonicalPayloadJson,
            JobPriority priority,
            int maxRetries,
            long timeoutMs,
            Instant scheduledAt,
            List<UUID> dependsOnJobIds
    ) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            String deps = dependsOnJobIds.stream().map(UUID::toString).sorted().reduce((a, b) -> a + "," + b).orElse("");
            String sched = scheduledAt == null ? "" : scheduledAt.toString();
            String material = "%s|%s|%s|%d|%d|%s|%s".formatted(jobType, canonicalPayloadJson, priority, maxRetries, timeoutMs, sched, deps);
            return HexFormat.of().formatHex(digest.digest(material.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    private void recordEvent(
            UUID jobId,
            String workerId,
            SchedulerEventType type,
            JobStatus from,
            JobStatus to,
            Long generation,
            String message,
            Instant now
    ) {
        SchedulerEventEntity event = new SchedulerEventEntity();
        event.setJobId(jobId);
        event.setWorkerId(workerId);
        event.setEventType(type);
        event.setFromStatus(from);
        event.setToStatus(to);
        event.setExecutionGeneration(generation);
        event.setMessage(message);
        event.setDetails("{}");
        event.setCreatedAt(now);
        eventRepository.save(event);
    }
}
