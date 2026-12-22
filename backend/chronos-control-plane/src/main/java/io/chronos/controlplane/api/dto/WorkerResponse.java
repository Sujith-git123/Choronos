package io.chronos.controlplane.api.dto;

import java.time.Instant;

public record WorkerResponse(
        String workerId,
        String hostname,
        int pid,
        String status,
        int poolCoreSize,
        int poolMaxSize,
        int queueCapacity,
        int activeThreads,
        int queuedTasks,
        int availableCapacity,
        double utilizationPct,
        long completedTasks,
        long failedTasks,
        Instant lastHeartbeatAt,
        Instant registeredAt
) {
}
