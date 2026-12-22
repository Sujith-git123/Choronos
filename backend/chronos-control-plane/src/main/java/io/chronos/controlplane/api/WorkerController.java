package io.chronos.controlplane.api;

import io.chronos.controlplane.api.dto.ApiResponse;
import io.chronos.controlplane.api.dto.WorkerHeartbeatResponse;
import io.chronos.controlplane.api.dto.WorkerResponse;
import io.chronos.controlplane.service.WorkerQueryService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/workers")
@Tag(name = "Workers", description = "Distributed worker registry and heartbeat telemetry endpoints")
public class WorkerController {
    private final WorkerQueryService workerQueryService;

    public WorkerController(WorkerQueryService workerQueryService) {
        this.workerQueryService = workerQueryService;
    }

    @GetMapping
    @Operation(summary = "List registered worker nodes")
    public ResponseEntity<ApiResponse<List<WorkerResponse>>> list(@RequestParam(required = false) String status) {
        return ResponseEntity.ok(ApiResponse.of(workerQueryService.listWorkers(status)));
    }

    @GetMapping("/{workerId}")
    @Operation(summary = "Get worker node details by ID")
    public ResponseEntity<ApiResponse<WorkerResponse>> get(@PathVariable String workerId) {
        return ResponseEntity.ok(ApiResponse.of(workerQueryService.getWorker(workerId)));
    }

    @GetMapping("/{workerId}/heartbeats")
    @Operation(summary = "Get sampled worker heartbeat metrics")
    public ResponseEntity<ApiResponse<List<WorkerHeartbeatResponse>>> heartbeats(
            @PathVariable String workerId,
            @RequestParam(defaultValue = "30") int windowMinutes
    ) {
        return ResponseEntity.ok(ApiResponse.of(workerQueryService.getHeartbeats(workerId, windowMinutes)));
    }
}
