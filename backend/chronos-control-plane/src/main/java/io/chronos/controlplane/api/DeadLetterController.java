package io.chronos.controlplane.api;

import io.chronos.controlplane.api.dto.ApiResponse;
import io.chronos.controlplane.api.dto.DeadLetterJobResponse;
import io.chronos.controlplane.api.dto.JobResponse;
import io.chronos.controlplane.api.dto.PagedResponse;
import io.chronos.controlplane.service.DeadLetterService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/dead-letter")
@Tag(name = "Dead-Letter Queue", description = "Inspect and replay permanently failed jobs")
public class DeadLetterController {
    private final DeadLetterService deadLetterService;

    public DeadLetterController(DeadLetterService deadLetterService) {
        this.deadLetterService = deadLetterService;
    }

    @GetMapping
    @Operation(summary = "List dead-letter jobs with optional filtering")
    public ResponseEntity<PagedResponse<DeadLetterJobResponse>> list(
            @RequestParam(required = false) String reasonCode,
            @RequestParam(required = false) Boolean replayed,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {
        Pageable pageable = PageRequest.of(Math.max(0, page), Math.clamp(size, 1, 100), Sort.by(Sort.Direction.DESC, "movedAt"));
        return ResponseEntity.ok(PagedResponse.from(deadLetterService.list(reasonCode, replayed, pageable)));
    }

    @GetMapping("/{jobId}")
    @Operation(summary = "Inspect dead-letter details for a job")
    public ResponseEntity<ApiResponse<DeadLetterJobResponse>> get(@PathVariable UUID jobId) {
        return ResponseEntity.ok(ApiResponse.of(deadLetterService.getByJobId(jobId)));
    }

    @PostMapping("/{jobId}/replay")
    @Operation(summary = "Replay a dead-letter job back into QUEUED")
    public ResponseEntity<ApiResponse<JobResponse>> replay(@PathVariable UUID jobId) {
        return ResponseEntity.ok(ApiResponse.of(deadLetterService.replay(jobId)));
    }
}
