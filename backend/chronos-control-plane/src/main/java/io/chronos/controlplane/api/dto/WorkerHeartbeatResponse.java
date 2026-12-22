package io.chronos.controlplane.api.dto;

import java.time.Instant;

public record WorkerHeartbeatResponse(
        Long id,
        String workerId,
        Instant recordedAt,
        int activeThreads,
        int queuedTasks,
        long completedTasks,
        long failedTasks,
        Double cpuUsagePct,
        Long memoryUsedBytes,
        Long memoryMaxBytes
) {
}
