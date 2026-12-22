package io.chronos.controlplane.api;

import io.chronos.controlplane.api.dto.ApiResponse;
import io.chronos.controlplane.api.dto.JobExecutionResponse;
import io.chronos.controlplane.api.dto.JobResponse;
import io.chronos.controlplane.api.dto.JobTimelineResponse;
import io.chronos.controlplane.api.dto.PagedResponse;
import io.chronos.controlplane.api.dto.SubmitJobRequest;
import io.chronos.controlplane.service.JobManagementService;
import io.chronos.domain.model.JobPriority;
import io.chronos.domain.model.JobStatus;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/jobs")
@Tag(name = "Jobs", description = "Job submission, inspection, cancellation, and retry endpoints")
public class JobController {
    private static final Set<String> ALLOWED_SORT_FIELDS = Set.of("createdAt", "scheduledAt", "priority", "status");
    private static final int MAX_PAGE_SIZE = 100;

    private final JobManagementService jobService;

    public JobController(JobManagementService jobService) {
        this.jobService = jobService;
    }

    @PostMapping
    @Operation(summary = "Submit a new job (idempotent via Idempotency-Key header or body field)")
    public ResponseEntity<ApiResponse<JobResponse>> submitJob(
            @Valid @RequestBody SubmitJobRequest request,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKeyHeader
    ) {
        JobManagementService.SubmissionResult result = jobService.submitJob(request, idempotencyKeyHeader);
        if (result.created()) {
            URI location = URI.create("/api/v1/jobs/" + result.job().jobId());
            return ResponseEntity.created(location).body(ApiResponse.of(result.job()));
        }
        return ResponseEntity.ok(ApiResponse.of(result.job()));
    }

    @GetMapping
    @Operation(summary = "List jobs with filtering and pagination")
    public ResponseEntity<PagedResponse<JobResponse>> listJobs(
            @RequestParam(required = false) List<JobStatus> status,
            @RequestParam(required = false) JobPriority priority,
            @RequestParam(required = false) String jobType,
            @RequestParam(required = false) String workerId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(defaultValue = "createdAt,desc") String sort
    ) {
        Pageable pageable = toSafePageable(page, size, sort);
        Page<JobResponse> result = jobService.listJobs(status, priority, jobType, workerId, pageable);
        return ResponseEntity.ok(PagedResponse.from(result));
    }

    @GetMapping("/{jobId}")
    @Operation(summary = "Get job details by ID")
    public ResponseEntity<ApiResponse<JobResponse>> getJob(@PathVariable UUID jobId) {
        return ResponseEntity.ok(ApiResponse.of(jobService.getJob(jobId)));
    }

    @GetMapping("/{jobId}/timeline")
    @Operation(summary = "Get chronological execution timeline events for a job")
    public ResponseEntity<ApiResponse<JobTimelineResponse>> getTimeline(@PathVariable UUID jobId) {
        return ResponseEntity.ok(ApiResponse.of(jobService.getTimeline(jobId)));
    }

    @GetMapping("/{jobId}/executions")
    @Operation(summary = "List attempt execution history for a job")
    public ResponseEntity<PagedResponse<JobExecutionResponse>> listExecutions(
            @PathVariable UUID jobId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {
        Pageable pageable = PageRequest.of(Math.max(0, page), Math.clamp(size, 1, MAX_PAGE_SIZE));
        return ResponseEntity.ok(PagedResponse.from(jobService.listExecutions(jobId, pageable)));
    }

    @PostMapping("/{jobId}/cancel")
    @Operation(summary = "Cancel a queued job or request cooperative cancellation of a running job")
    public ResponseEntity<ApiResponse<JobResponse>> cancelJob(@PathVariable UUID jobId) {
        JobManagementService.CancellationResult result = jobService.cancelJob(jobId);
        HttpStatus status = result.immediate() ? HttpStatus.OK : HttpStatus.ACCEPTED;
        return ResponseEntity.status(status).body(ApiResponse.of(result.job()));
    }

    @DeleteMapping("/{jobId}")
    @Operation(summary = "Soft-cancel job while preserving immutable audit history")
    public ResponseEntity<ApiResponse<JobResponse>> deleteJob(@PathVariable UUID jobId) {
        return cancelJob(jobId);
    }

    @PostMapping("/{jobId}/retry")
    @Operation(summary = "Manually retry a FAILED or DEAD_LETTER job")
    public ResponseEntity<ApiResponse<JobResponse>> retryJob(@PathVariable UUID jobId) {
        return ResponseEntity.ok(ApiResponse.of(jobService.retryJob(jobId)));
    }

    private Pageable toSafePageable(int page, int size, String sortParam) {
        int safePage = Math.max(0, page);
        int safeSize = Math.clamp(size, 1, MAX_PAGE_SIZE);
        String[] parts = sortParam.split(",", 2);
        String field = parts[0].trim();
        if (!ALLOWED_SORT_FIELDS.contains(field)) {
            throw new IllegalArgumentException("Unsupported sort field: " + field);
        }
        Sort.Direction direction = (parts.length > 1 && "asc".equalsIgnoreCase(parts[1].trim()))
                ? Sort.Direction.ASC
                : Sort.Direction.DESC;
        return PageRequest.of(safePage, safeSize, Sort.by(direction, field));
    }
}
