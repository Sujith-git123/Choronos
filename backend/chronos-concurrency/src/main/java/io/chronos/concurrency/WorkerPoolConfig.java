package io.chronos.concurrency;

import java.time.Duration;
import java.util.Map;
import java.util.Objects;

/**
 * Immutable configuration for a {@link ChronosWorkerPool}.
 */
public record WorkerPoolConfig(
        String workerId,
        int corePoolSize,
        int maxPoolSize,
        Duration keepAliveTime,
        int queueCapacity,
        Duration shutdownGracePeriod,
        Map<String, Integer> perJobTypeConcurrencyLimits
) {
    public WorkerPoolConfig {
        if (workerId == null || workerId.isBlank()) {
            throw new IllegalArgumentException("workerId must not be blank");
        }
        if (corePoolSize < 1) {
            throw new IllegalArgumentException("corePoolSize must be >= 1");
        }
        if (maxPoolSize < corePoolSize) {
            throw new IllegalArgumentException("maxPoolSize must be >= corePoolSize");
        }
        Objects.requireNonNull(keepAliveTime, "keepAliveTime must not be null");
        if (keepAliveTime.isNegative()) {
            throw new IllegalArgumentException("keepAliveTime must be >= 0");
        }
        if (queueCapacity < 1) {
            throw new IllegalArgumentException("queueCapacity must be >= 1");
        }
        Objects.requireNonNull(shutdownGracePeriod, "shutdownGracePeriod must not be null");
        perJobTypeConcurrencyLimits = perJobTypeConcurrencyLimits == null
                ? Map.of()
                : Map.copyOf(perJobTypeConcurrencyLimits);
    }

    public static WorkerPoolConfig defaults(String workerId) {
        return new WorkerPoolConfig(
                workerId,
                Math.max(2, Runtime.getRuntime().availableProcessors() / 2),
                Math.max(4, Runtime.getRuntime().availableProcessors()),
                Duration.ofSeconds(60),
                64,
                Duration.ofSeconds(30),
                Map.of()
        );
    }
}
