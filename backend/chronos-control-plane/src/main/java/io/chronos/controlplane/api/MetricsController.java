package io.chronos.controlplane.api;

import io.chronos.controlplane.api.dto.ApiResponse;
import io.chronos.controlplane.service.MetricsQueryService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/metrics")
@Tag(name = "Monitoring", description = "Real-time operational metrics computed from persisted execution data")
public class MetricsController {
    private final MetricsQueryService metricsService;

    public MetricsController(MetricsQueryService metricsService) {
        this.metricsService = metricsService;
    }

    @GetMapping("/overview")
    @Operation(summary = "High-level KPI snapshot")
    public ResponseEntity<ApiResponse<MetricsQueryService.OverviewMetrics>> overview() {
        return ResponseEntity.ok(ApiResponse.of(metricsService.getOverview()));
    }

    @GetMapping("/throughput")
    @Operation(summary = "Bucketed job throughput series")
    public ResponseEntity<ApiResponse<List<MetricsQueryService.ThroughputBucket>>> throughput(
            @RequestParam(defaultValue = "60") int windowMinutes,
            @RequestParam(defaultValue = "60") int bucketSeconds
    ) {
        return ResponseEntity.ok(ApiResponse.of(metricsService.getThroughput(windowMinutes, bucketSeconds)));
    }

    @GetMapping("/latency")
    @Operation(summary = "Execution latency percentiles (avg, p50, p95, p99, max)")
    public ResponseEntity<ApiResponse<MetricsQueryService.LatencyMetrics>> latency(
            @RequestParam(defaultValue = "60") int windowMinutes,
            @RequestParam(required = false) String jobType
    ) {
        return ResponseEntity.ok(ApiResponse.of(metricsService.getLatency(windowMinutes, jobType)));
    }

    @GetMapping("/failures")
    @Operation(summary = "Failure, retry, timeout, lease-expiration, and fencing breakdown")
    public ResponseEntity<ApiResponse<MetricsQueryService.FailureMetrics>> failures(
            @RequestParam(defaultValue = "60") int windowMinutes
    ) {
        return ResponseEntity.ok(ApiResponse.of(metricsService.getFailures(windowMinutes)));
    }
}
