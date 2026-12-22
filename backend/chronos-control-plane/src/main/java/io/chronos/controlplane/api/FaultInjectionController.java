package io.chronos.controlplane.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.chronos.controlplane.api.dto.ApiResponse;
import io.chronos.controlplane.api.dto.JobResponse;
import io.chronos.controlplane.api.dto.SubmitJobRequest;
import io.chronos.controlplane.service.JobManagementService;
import io.chronos.domain.exception.WorkerNotFoundException;
import io.chronos.domain.model.JobPriority;
import io.chronos.domain.model.SchedulerEventType;
import io.chronos.persistence.entity.SchedulerEventEntity;
import io.chronos.persistence.entity.WorkerEntity;
import io.chronos.persistence.repository.SchedulerEventJpaRepository;
import io.chronos.persistence.repository.WorkerJpaRepository;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Isolated Fault Injection Lab endpoints for demos and chaos testing.
 * Strictly disabled by default; enabled only when {@code chronos.fault-injection.enabled=true}.
 */
@RestController
@RequestMapping("/api/v1/lab")
@ConditionalOnProperty(prefix = "chronos.fault-injection", name = "enabled", havingValue = "true")
@Tag(name = "Fault Injection Lab", description = "Controlled chaos & load simulation (dev/demo profiles only)")
public class FaultInjectionController {
    private static final Logger log = LoggerFactory.getLogger(FaultInjectionController.class);
    private static final List<String> BURST_TYPES = List.of(
            "EMAIL_SIMULATION", "REPORT_GENERATION", "DATA_PROCESSING", "IMAGE_PROCESSING"
    );

    private final JobManagementService jobService;
    private final WorkerJpaRepository workerRepository;
    private final SchedulerEventJpaRepository eventRepository;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final AtomicLong artificialDelayMs = new AtomicLong(0L);

    public FaultInjectionController(
            JobManagementService jobService,
            WorkerJpaRepository workerRepository,
            SchedulerEventJpaRepository eventRepository,
            ObjectMapper objectMapper,
            Clock clock
    ) {
        this.jobService = jobService;
        this.workerRepository = workerRepository;
        this.eventRepository = eventRepository;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    public record BurstRequest(@Min(1) @Max(500) int count, JobPriority priority) {}
    public record RandomFailureRequest(
            @Min(1) @Max(200) int count,
            @DecimalMin("0.0") @DecimalMax("1.0") double failureProbability,
            @DecimalMin("0.0") @DecimalMax("1.0") double retryableProbability,
            @Min(0) @Max(5) int maxRetries
    ) {}
    public record PriorityFloodRequest(@Min(1) @Max(100) int highCount, @Min(1) @Max(20) int lowCount) {}
    public record DelayProfileRequest(@Min(0) @Max(30_000) long delayMs) {}
    public record LabActionSummary(String action, int jobsSubmitted, List<UUID> sampleJobIds, Map<String, Object> details) {}

    @PostMapping("/jobs/burst")
    @Operation(summary = "Submit a bounded burst of simulated jobs tagged _labSimulation=true")
    public ResponseEntity<ApiResponse<LabActionSummary>> submitBurst(@Valid @RequestBody BurstRequest req) {
        long delay = artificialDelayMs.get();
        List<UUID> ids = new ArrayList<>(req.count());
        JobPriority[] priorities = JobPriority.values();

        for (int i = 0; i < req.count(); i++) {
            String type = BURST_TYPES.get(i % BURST_TYPES.size());
            JobPriority priority = req.priority() != null ? req.priority() : priorities[i % priorities.length];
            ObjectNode payload = baseLabPayload();
            payload.put("to", "sim-" + i + "@chronos.io");
            payload.put("reportName", "lab-report-" + i);
            payload.put("records", 5_000);
            payload.put("width", 64);
            payload.put("height", 64);
            payload.put("simulateDelayMs", delay > 0 ? delay : 100);
            JobResponse submitted = jobService.submitJob(
                    new SubmitJobRequest(type, payload, priority, null, 3, 30_000L, null, List.of()), null
            ).job();
            ids.add(submitted.jobId());
        }
        log.warn("FAULT_LAB: submitted burst of {} simulated jobs (delayMs={})", req.count(), delay);
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(ApiResponse.of(
                new LabActionSummary("JOB_BURST", ids.size(), ids.subList(0, Math.min(10, ids.size())),
                        Map.of("delayMs", delay))
        ));
    }

    @PostMapping("/jobs/random-failures")
    @Operation(summary = "Submit jobs configured to fail probabilistically")
    public ResponseEntity<ApiResponse<LabActionSummary>> submitRandomFailures(@Valid @RequestBody RandomFailureRequest req) {
        List<UUID> ids = new ArrayList<>(req.count());
        for (int i = 0; i < req.count(); i++) {
            ObjectNode payload = baseLabPayload();
            payload.put("failureProbability", req.failureProbability());
            payload.put("retryableProbability", req.retryableProbability());
            JobResponse submitted = jobService.submitJob(
                    new SubmitJobRequest("RANDOM_FAILURE", payload, JobPriority.MEDIUM, null, req.maxRetries(), 15_000L, null, List.of()),
                    null
            ).job();
            ids.add(submitted.jobId());
        }
        log.warn("FAULT_LAB: submitted {} random-failure jobs (pFail={}, pRetry={})",
                req.count(), req.failureProbability(), req.retryableProbability());
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(ApiResponse.of(
                new LabActionSummary("RANDOM_FAILURES", ids.size(), ids.subList(0, Math.min(10, ids.size())),
                        Map.of("failureProbability", req.failureProbability(), "retryableProbability", req.retryableProbability()))
        ));
    }

    @PostMapping("/jobs/high-priority-flood")
    @Operation(summary = "Submit LOW and HIGH priority jobs together to demonstrate anti-starvation aging")
    public ResponseEntity<ApiResponse<LabActionSummary>> priorityFlood(@Valid @RequestBody PriorityFloodRequest req) {
        List<UUID> ids = new ArrayList<>();
        for (int i = 0; i < req.lowCount(); i++) {
            ObjectNode payload = baseLabPayload();
            payload.put("to", "aged-low-" + i + "@chronos.io");
            payload.put("simulateDelayMs", artificialDelayMs.get());
            ids.add(jobService.submitJob(
                    new SubmitJobRequest("EMAIL_SIMULATION", payload, JobPriority.LOW, null, 3, 30_000L, null, List.of()), null
            ).job().jobId());
        }
        for (int i = 0; i < req.highCount(); i++) {
            ObjectNode payload = baseLabPayload();
            payload.put("to", "flood-high-" + i + "@chronos.io");
            payload.put("simulateDelayMs", artificialDelayMs.get());
            ids.add(jobService.submitJob(
                    new SubmitJobRequest("EMAIL_SIMULATION", payload, JobPriority.HIGH, null, 3, 30_000L, null, List.of()), null
            ).job().jobId());
        }
        log.warn("FAULT_LAB: submitted priority flood (low={}, high={})", req.lowCount(), req.highCount());
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(ApiResponse.of(
                new LabActionSummary("HIGH_PRIORITY_FLOOD", ids.size(), ids.subList(0, Math.min(10, ids.size())),
                        Map.of("lowCount", req.lowCount(), "highCount", req.highCount()))
        ));
    }

    @PostMapping("/delay-profile")
    @Operation(summary = "Set artificial execution delay applied to subsequent lab jobs")
    public ResponseEntity<ApiResponse<Map<String, Object>>> setDelayProfile(@Valid @RequestBody DelayProfileRequest req) {
        long previous = artificialDelayMs.getAndSet(req.delayMs());
        log.warn("FAULT_LAB: updated artificial delay profile {}ms -> {}ms", previous, req.delayMs());
        return ResponseEntity.ok(ApiResponse.of(Map.of("previousDelayMs", previous, "currentDelayMs", req.delayMs())));
    }

    @PostMapping("/workers/{workerId}/simulate-crash")
    @Transactional
    @Operation(summary = "Simulate worker failure by expiring its heartbeat so LeaseReaper marks it DEAD and recovers leases")
    public ResponseEntity<ApiResponse<Map<String, Object>>> simulateWorkerCrash(@PathVariable String workerId) {
        WorkerEntity worker = workerRepository.findById(workerId)
                .orElseThrow(() -> new WorkerNotFoundException(workerId));
        Instant expiredHb = clock.instant().minus(Duration.ofMinutes(5));
        worker.setLastHeartbeatAt(expiredHb);
        worker.setStatus("DEAD");
        workerRepository.save(worker);

        SchedulerEventEntity event = new SchedulerEventEntity();
        event.setWorkerId(workerId);
        event.setEventType(SchedulerEventType.WORKER_MARKED_DEAD);
        event.setMessage("FAULT_LAB: Simulated worker crash (heartbeat backdated 5m)");
        event.setDetails("{\"_labSimulation\":true}");
        event.setCreatedAt(clock.instant());
        eventRepository.save(event);

        log.warn("FAULT_LAB: simulated crash for workerId={}", workerId);
        return ResponseEntity.ok(ApiResponse.of(Map.of(
                "workerId", workerId,
                "status", "DEAD",
                "simulatedHeartbeatAt", expiredHb.toString()
        )));
    }

    private ObjectNode baseLabPayload() {
        ObjectNode node = objectMapper.createObjectNode();
        node.put("_labSimulation", true);
        return node;
    }
}
