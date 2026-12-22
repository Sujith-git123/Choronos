package io.chronos.worker;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.Map;
import java.util.UUID;

@ConfigurationProperties(prefix = "chronos.worker")
public record WorkerProperties(
        String workerId,
        int poolCoreSize,
        int poolMaxSize,
        int queueCapacity,
        int maxClaimBatchSize,
        int leaseSeconds,
        long heartbeatIntervalMs,
        long pollIntervalMs,
        long shutdownGraceSeconds,
        int agingIntervalSeconds,
        int agingBoost,
        int agingMaxBoost,
        long retryInitialDelayMs,
        long retryMaxDelayMs,
        boolean retryJitterEnabled,
        boolean redisWakeupEnabled,
        Map<String, Integer> perJobTypeLimits
) {
    public WorkerProperties {
        if (workerId == null || workerId.isBlank()) {
            workerId = "worker-" + UUID.randomUUID().toString().substring(0, 8);
        }
        if (poolCoreSize < 1) poolCoreSize = 4;
        if (poolMaxSize < poolCoreSize) poolMaxSize = Math.max(poolCoreSize, 8);
        if (queueCapacity < 1) queueCapacity = 64;
        if (maxClaimBatchSize < 1) maxClaimBatchSize = Math.min(queueCapacity, 16);
        if (leaseSeconds < 5) leaseSeconds = 30;
        if (heartbeatIntervalMs < 200) heartbeatIntervalMs = 5_000;
        if (pollIntervalMs < 50) pollIntervalMs = 500;
        if (shutdownGraceSeconds < 1) shutdownGraceSeconds = 30;
        if (agingIntervalSeconds < 1) agingIntervalSeconds = 15;
        if (agingBoost < 0) agingBoost = 15;
        if (agingMaxBoost < 0) agingMaxBoost = 200;
        if (retryInitialDelayMs < 50) retryInitialDelayMs = 1_000;
        if (retryMaxDelayMs < retryInitialDelayMs) retryMaxDelayMs = 60_000;
        if (perJobTypeLimits == null) perJobTypeLimits = Map.of();
    }
}
