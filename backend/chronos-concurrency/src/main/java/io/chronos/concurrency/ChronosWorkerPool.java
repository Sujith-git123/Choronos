package io.chronos.concurrency;

import io.chronos.domain.model.JobPriority;
import io.chronos.domain.policy.AgingPolicy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionHandler;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * Custom bounded execution pool for Chronos workers.
 *
 * <p>Guarantees:
 * <ul>
 *     <li>Strictly bounded queue ({@link BoundedPriorityBlockingQueue}) — zero unbounded heap growth.</li>
 *     <li>Anti-starvation priority ordering via {@link AgingPolicy}.</li>
 *     <li>Explicit backpressure via {@link ReleaseLeaseBackpressureHandler}: rejected tasks are never
 *         silently dropped and never executed on the claimer/heartbeat thread.</li>
 *     <li>Optional per-{@code jobType} {@link Semaphore} bulkhead limiting concurrent heavy tasks.</li>
 *     <li>Deterministic graceful shutdown returning unstarted queued jobs to the release callback.</li>
 * </ul>
 */
public final class ChronosWorkerPool implements AutoCloseable {
    private static final Logger log = LoggerFactory.getLogger(ChronosWorkerPool.class);

    private final WorkerPoolConfig config;
    private final AgingPolicy agingPolicy;
    private final BoundedPriorityBlockingQueue<Runnable> workQueue;
    private final ThreadPoolExecutor executor;
    private final ChronosWorkerMetrics metrics;
    private final Map<String, Semaphore> jobTypeBulkheads = new ConcurrentHashMap<>();
    private final AtomicBoolean claimPaused = new AtomicBoolean(false);
    private final AtomicBoolean draining = new AtomicBoolean(false);
    private final Consumer<UUID> leaseReleaseCallback;
    private final boolean autoRecordOutcomes;
    private final Runnable onGracePeriodExpired;

    public ChronosWorkerPool(
            WorkerPoolConfig config,
            AgingPolicy agingPolicy,
            Clock clock,
            ChronosWorkerMetrics metrics,
            Consumer<UUID> leaseReleaseCallback
    ) {
        this(config, agingPolicy, clock, metrics, leaseReleaseCallback, true, () -> {});
    }

    public ChronosWorkerPool(
            WorkerPoolConfig config,
            AgingPolicy agingPolicy,
            Clock clock,
            ChronosWorkerMetrics metrics,
            Consumer<UUID> leaseReleaseCallback,
            boolean autoRecordOutcomes,
            Runnable onGracePeriodExpired
    ) {
        this.config = Objects.requireNonNull(config, "config must not be null");
        this.agingPolicy = Objects.requireNonNull(agingPolicy, "agingPolicy must not be null");
        this.metrics = Objects.requireNonNull(metrics, "metrics must not be null");
        this.leaseReleaseCallback = Objects.requireNonNull(leaseReleaseCallback, "leaseReleaseCallback must not be null");
        this.autoRecordOutcomes = autoRecordOutcomes;
        this.onGracePeriodExpired = onGracePeriodExpired == null ? () -> {} : onGracePeriodExpired;

        config.perJobTypeConcurrencyLimits().forEach((type, limit) -> {
            if (limit != null && limit > 0) {
                jobTypeBulkheads.put(type, new Semaphore(limit, true));
            }
        });

        this.workQueue = new BoundedPriorityBlockingQueue<>(
                config.queueCapacity(),
                PrioritizedRunnable.agingComparator(agingPolicy, clock)
        );

        RejectedExecutionHandler backpressureHandler = (runnable, pool) -> {
            metrics.recordRejected();
            claimPaused.set(true);
            if (runnable instanceof PrioritizedRunnable pr) {
                pr.markRejected();
                log.warn("Backpressure triggered on workerId={}: releasing unstarted jobId={} type={}",
                        config.workerId(), pr.jobId(), pr.jobType());
                leaseReleaseCallback.accept(pr.jobId());
            } else {
                log.warn("Backpressure triggered on workerId={}: task rejected", config.workerId());
            }
        };

        this.executor = new ThreadPoolExecutor(
                config.corePoolSize(),
                config.maxPoolSize(),
                config.keepAliveTime().toMillis(),
                TimeUnit.MILLISECONDS,
                workQueue,
                new NamedWorkerThreadFactory("chronos-worker-" + config.workerId(), false),
                backpressureHandler
        );
    }

    /**
     * Attempts to enqueue a prioritized job task without blocking the caller.
     *
     * @return {@code true} if accepted into the pool, {@code false} if rejected (lease release callback fired).
     */
    public boolean submit(UUID jobId, String jobType, JobPriority priority, Instant availableAt, Runnable task) {
        Objects.requireNonNull(jobId, "jobId must not be null");
        Objects.requireNonNull(jobType, "jobType must not be null");
        Objects.requireNonNull(priority, "priority must not be null");
        Objects.requireNonNull(availableAt, "availableAt must not be null");
        Objects.requireNonNull(task, "task must not be null");

        if (draining.get()) {
            metrics.recordRejected();
            leaseReleaseCallback.accept(jobId);
            return false;
        }

        Semaphore bulkhead = jobTypeBulkheads.get(jobType);
        Runnable guarded = () -> {
            if (bulkhead != null) {
                try {
                    bulkhead.acquire();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    leaseReleaseCallback.accept(jobId);
                    return;
                }
            }
            metrics.recordExecutionStarted();
            try {
                task.run();
                if (autoRecordOutcomes) {
                    metrics.recordCompleted(jobType);
                }
            } catch (RuntimeException e) {
                if (autoRecordOutcomes) {
                    metrics.recordFailed(jobType);
                }
                throw e;
            } finally {
                metrics.recordExecutionFinished();
                if (bulkhead != null) {
                    bulkhead.release();
                }
                if (workQueue.remainingCapacity() > 0 && claimPaused.get()) {
                    claimPaused.set(false);
                }
            }
        };

        metrics.recordSubmitted();
        PrioritizedRunnable prioritized = new PrioritizedRunnable(jobId, jobType, priority, availableAt, agingPolicy, guarded);
        executor.execute(prioritized);
        return !prioritized.wasRejected();
    }

    public boolean isClaimPaused() {
        return claimPaused.get() || draining.get() || workQueue.remainingCapacity() == 0;
    }

    public boolean isDraining() {
        return draining.get();
    }

    public int remainingCapacity() {
        return workQueue.remainingCapacity();
    }

    public int queuedTaskCount() {
        return workQueue.size();
    }

    public int activeThreads() {
        return executor.getActiveCount();
    }

    public WorkerPoolConfig config() {
        return config;
    }

    public ChronosWorkerMetrics metrics() {
        return metrics;
    }

    public PoolSnapshot snapshot() {
        int active = executor.getActiveCount();
        int max = config.maxPoolSize();
        double utilizationPct = max == 0 ? 0.0 : (active * 100.0) / max;
        return new PoolSnapshot(
                config.workerId(),
                executor.getPoolSize(),
                active,
                config.corePoolSize(),
                max,
                workQueue.size(),
                config.queueCapacity(),
                workQueue.remainingCapacity(),
                utilizationPct,
                draining.get(),
                claimPaused.get(),
                metrics.snapshot()
        );
    }

    /**
     * Initiates graceful shutdown: stops accepting new tasks, releases unstarted queued jobs immediately,
     * awaits completion of in-flight tasks up to {@code shutdownGracePeriod}, then interrupts stragglers.
     */
    public ShutdownReport gracefulShutdown() {
        if (!draining.compareAndSet(false, true)) {
            return new ShutdownReport(0, true);
        }
        log.info("Starting graceful shutdown for workerId={} (queued={}, active={})",
                config.workerId(), workQueue.size(), executor.getActiveCount());

        executor.shutdown();

        List<Runnable> unstarted = new ArrayList<>();
        workQueue.drainTo(unstarted);
        int released = releaseUnstarted(unstarted);

        boolean terminatedCleanly;
        try {
            terminatedCleanly = executor.awaitTermination(
                    config.shutdownGracePeriod().toMillis(),
                    TimeUnit.MILLISECONDS
            );
            if (!terminatedCleanly) {
                log.warn("Grace period elapsed for workerId={}; signalling cooperative cancellation before shutdownNow", config.workerId());
                onGracePeriodExpired.run();
                List<Runnable> remaining = executor.shutdownNow();
                released += releaseUnstarted(remaining);
                terminatedCleanly = executor.awaitTermination(Duration.ofSeconds(5).toMillis(), TimeUnit.MILLISECONDS);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            List<Runnable> remaining = executor.shutdownNow();
            released += releaseUnstarted(remaining);
            terminatedCleanly = false;
        }

        log.info("Graceful shutdown complete for workerId={} (releasedQueued={}, clean={})",
                config.workerId(), released, terminatedCleanly);
        return new ShutdownReport(released, terminatedCleanly);
    }

    private int releaseUnstarted(List<Runnable> tasks) {
        int released = 0;
        for (Runnable r : tasks) {
            if (r instanceof PrioritizedRunnable pr) {
                leaseReleaseCallback.accept(pr.jobId());
                released++;
            }
        }
        return released;
    }

    @Override
    public void close() {
        gracefulShutdown();
    }

    public record ShutdownReport(int releasedQueuedJobs, boolean terminatedCleanly) {
    }

    public record PoolSnapshot(
            String workerId,
            int currentPoolSize,
            int activeThreads,
            int corePoolSize,
            int maxPoolSize,
            int queuedTasks,
            int queueCapacity,
            int availableCapacity,
            double utilizationPct,
            boolean draining,
            boolean claimPaused,
            ChronosWorkerMetrics.Snapshot metrics
    ) {
    }
}
