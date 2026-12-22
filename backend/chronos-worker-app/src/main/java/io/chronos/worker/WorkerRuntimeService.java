package io.chronos.worker;

import io.chronos.concurrency.ChronosWorkerMetrics;
import io.chronos.concurrency.ChronosWorkerPool;
import io.chronos.concurrency.NamedWorkerThreadFactory;
import io.chronos.concurrency.WorkerPoolConfig;
import io.chronos.coordination.ClaimedJob;
import io.chronos.coordination.CoordinationRepository;
import io.chronos.coordination.ExecutionToken;
import io.chronos.coordination.LeaseRenewalResult;
import io.chronos.domain.model.CancelReason;
import io.chronos.domain.model.JobExecutionStatus;
import io.chronos.domain.policy.AgingPolicy;
import io.chronos.domain.policy.RetryPolicy;
import io.chronos.domain.spi.JobContext;
import io.chronos.domain.spi.JobResult;
import io.chronos.execution.JobExecutionEngine;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.context.SmartLifecycle;

import java.lang.management.ManagementFactory;
import java.lang.management.OperatingSystemMXBean;
import java.net.InetAddress;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Coordinates an independent Chronos worker JVM lifecycle:
 * registration, isolated heartbeat/lease renewal, isolated timeout enforcement,
 * capacity-aware claiming, fenced result persistence, and graceful shutdown.
 */
public class WorkerRuntimeService implements SmartLifecycle {
    private static final Logger log = LoggerFactory.getLogger(WorkerRuntimeService.class);

    private final WorkerProperties props;
    private final CoordinationRepository coordination;
    private final JobExecutionEngine executionEngine;
    private final AgingPolicy agingPolicy;
    private final RetryPolicy retryPolicy;
    private final Clock clock;
    private final ChronosWorkerMetrics metrics = new ChronosWorkerMetrics();

    private final ConcurrentHashMap<UUID, ActiveExecution> activeExecutions = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, ClaimedJob> claimedIndex = new ConcurrentHashMap<>();
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicBoolean crashSimulated = new AtomicBoolean(false);
    private final AtomicInteger consecutiveClaimErrors = new AtomicInteger(0);

    private ChronosWorkerPool workerPool;
    private ScheduledExecutorService claimerExecutor;
    private ScheduledExecutorService heartbeatExecutor;
    private ScheduledExecutorService timeoutExecutor;

    public WorkerRuntimeService(
            WorkerProperties props,
            CoordinationRepository coordination,
            JobExecutionEngine executionEngine,
            Clock clock
    ) {
        this.props = Objects.requireNonNull(props, "props must not be null");
        this.coordination = Objects.requireNonNull(coordination, "coordination must not be null");
        this.executionEngine = Objects.requireNonNull(executionEngine, "executionEngine must not be null");
        this.agingPolicy = new AgingPolicy(
                Duration.ofSeconds(props.agingIntervalSeconds()),
                props.agingBoost(),
                props.agingMaxBoost()
        );
        this.retryPolicy = new RetryPolicy(
                Duration.ofMillis(props.retryInitialDelayMs()),
                Duration.ofMillis(props.retryMaxDelayMs()),
                props.retryJitterEnabled()
        );
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Override
    public void start() {
        if (!running.compareAndSet(false, true)) {
            return;
        }
        WorkerPoolConfig poolConfig = new WorkerPoolConfig(
                props.workerId(),
                props.poolCoreSize(),
                props.poolMaxSize(),
                Duration.ofSeconds(60),
                props.queueCapacity(),
                Duration.ofSeconds(props.shutdownGraceSeconds()),
                props.perJobTypeLimits()
        );

        this.workerPool = new ChronosWorkerPool(
                poolConfig,
                agingPolicy,
                clock,
                metrics,
                this::releaseUnstartedLease,
                false,
                this::cancelAllActiveForShutdown
        );
        this.claimerExecutor = Executors.newSingleThreadScheduledExecutor(
                new NamedWorkerThreadFactory("chronos-claimer-" + props.workerId(), true));
        this.heartbeatExecutor = Executors.newSingleThreadScheduledExecutor(
                new NamedWorkerThreadFactory("chronos-heartbeat-" + props.workerId(), true));
        this.timeoutExecutor = Executors.newSingleThreadScheduledExecutor(
                new NamedWorkerThreadFactory("chronos-timeout-" + props.workerId(), true));

        registerWorkerSafely();

        heartbeatExecutor.scheduleAtFixedRate(
                this::heartbeatTick,
                props.heartbeatIntervalMs(),
                props.heartbeatIntervalMs(),
                TimeUnit.MILLISECONDS
        );
        claimerExecutor.scheduleWithFixedDelay(
                this::claimTick,
                50L,
                props.pollIntervalMs(),
                TimeUnit.MILLISECONDS
        );

        log.info("Chronos worker started: id={} core={} max={} queueCap={} lease={}s",
                props.workerId(), props.poolCoreSize(), props.poolMaxSize(), props.queueCapacity(), props.leaseSeconds());
    }

    /**
     * Triggered by Redis wakeup doorbell (best-effort) to claim immediately instead of waiting for next poll tick.
     */
    public void triggerImmediateClaim() {
        if (running.get() && !crashSimulated.get() && claimerExecutor != null && !claimerExecutor.isShutdown()) {
            claimerExecutor.execute(this::claimTick);
        }
    }

    /**
     * Fault-injection hook: halts heartbeats and claims without graceful shutdown so lease recovery can be observed.
     */
    public void simulateCrash() {
        crashSimulated.set(true);
        log.warn("SIMULATED CRASH activated on workerId={}: heartbeats and claiming halted", props.workerId());
    }

    public ChronosWorkerPool.PoolSnapshot poolSnapshot() {
        return workerPool == null ? null : workerPool.snapshot();
    }

    public ChronosWorkerMetrics metrics() {
        return metrics;
    }

    public String workerId() {
        return props.workerId();
    }

    void claimTick() {
        if (!running.get() || crashSimulated.get() || workerPool.isClaimPaused()) {
            return;
        }
        int remaining = workerPool.remainingCapacity();
        int batchSize = Math.min(props.maxClaimBatchSize(), remaining);
        if (batchSize <= 0) {
            return;
        }
        try {
            List<ClaimedJob> claimed = coordination.claimBatch(
                    props.workerId(),
                    batchSize,
                    props.leaseSeconds(),
                    props.agingIntervalSeconds(),
                    props.agingBoost(),
                    props.agingMaxBoost()
            );
            consecutiveClaimErrors.set(0);
            for (ClaimedJob job : claimed) {
                claimedIndex.put(job.jobId(), job);
                boolean accepted = workerPool.submit(
                        job.jobId(),
                        job.jobType(),
                        job.priority(),
                        job.availableAt(),
                        () -> executeClaimedJob(job)
                );
                if (!accepted) {
                    claimedIndex.remove(job.jobId());
                }
            }
        } catch (RuntimeException e) {
            int failures = consecutiveClaimErrors.incrementAndGet();
            log.warn("Claim cycle failed on workerId={} (consecutive={}): {}",
                    props.workerId(), failures, e.getMessage());
        }
    }

    void heartbeatTick() {
        if (!running.get() || crashSimulated.get()) {
            return;
        }
        try {
            double cpu = readProcessOrSystemCpuLoad();
            Runtime rt = Runtime.getRuntime();
            long usedMem = rt.totalMemory() - rt.freeMemory();
            long maxMem = rt.maxMemory();

            coordination.recordWorkerHeartbeat(
                    props.workerId(),
                    new CoordinationRepository.HeartbeatMetrics(
                            workerPool.activeThreads(),
                            workerPool.queuedTaskCount(),
                            metrics.totalCompleted(),
                            metrics.totalFailed(),
                            cpu,
                            usedMem,
                            maxMem
                    )
            );

            // Renew ALL held leases (both actively executing AND waiting in local bounded queue)
            List<ExecutionToken> tokens = claimedIndex.values().stream()
                    .map(job -> new ExecutionToken(job.jobId(), job.executionGeneration()))
                    .toList();

            if (!tokens.isEmpty()) {
                LeaseRenewalResult renewal = coordination.renewLeases(props.workerId(), tokens, props.leaseSeconds());
                for (UUID cancelId : renewal.cancelledJobIds()) {
                    ActiveExecution exec = activeExecutions.get(cancelId);
                    if (exec != null) {
                        log.info("Heartbeat delivered CANCEL_REQUESTED for jobId={} gen={}",
                                cancelId, exec.job.executionGeneration());
                        exec.context.requestCancel(CancelReason.OPERATOR);
                        exec.thread.interrupt();
                    }
                }
                for (UUID fencedId : renewal.fencedOutJobIds()) {
                    ActiveExecution exec = activeExecutions.get(fencedId);
                    if (exec != null && exec.fencedOut.compareAndSet(false, true)) {
                        metrics.recordFencedOut();
                        log.warn("Heartbeat detected lost lease (fenced out) for active jobId={} gen={}",
                                fencedId, exec.job.executionGeneration());
                        exec.context.requestCancel(CancelReason.SHUTDOWN);
                        exec.thread.interrupt();
                    } else if (exec == null) {
                        ClaimedJob queued = claimedIndex.remove(fencedId);
                        if (queued != null) {
                            metrics.recordFencedOut();
                            log.warn("Heartbeat detected lost lease for queued local jobId={} gen={}; skipping execution",
                                    fencedId, queued.executionGeneration());
                        }
                    }
                }
            }
        } catch (RuntimeException e) {
            log.warn("Heartbeat tick failed on workerId={}: {}", props.workerId(), e.getMessage());
        }
    }

    private void executeClaimedJob(ClaimedJob job) {
        ClaimedJob held = claimedIndex.get(job.jobId());
        if (held == null || held.executionGeneration() != job.executionGeneration()) {
            log.warn("Skipping execution of locally fenced/released jobId={} gen={}",
                    job.jobId(), job.executionGeneration());
            return;
        }
        Instant deadline = clock.instant().plus(job.executionTimeout());
        JobContext context = new JobContext(
                job.jobId(),
                job.jobType(),
                job.payloadJson(),
                job.executionGeneration(),
                job.attemptNumber(),
                job.idempotencyKey(),
                props.workerId(),
                deadline
        );
        Thread currentThread = Thread.currentThread();
        ScheduledFuture<?> timeoutTask = timeoutExecutor.schedule(() -> {
            if (context.requestCancel(CancelReason.TIMEOUT)) {
                log.warn("Timeout ({}ms) reached for jobId={} gen={}; interrupting worker thread",
                        job.executionTimeout().toMillis(), job.jobId(), job.executionGeneration());
                currentThread.interrupt();
            }
        }, job.executionTimeout().toMillis(), TimeUnit.MILLISECONDS);

        ActiveExecution active = new ActiveExecution(job, context, currentThread, timeoutTask, new AtomicBoolean(false));
        activeExecutions.put(job.jobId(), active);

        MDC.put("jobId", job.jobId().toString());
        MDC.put("workerId", props.workerId());
        MDC.put("executionGeneration", Long.toString(job.executionGeneration()));
        try {
            JobExecutionEngine.ExecutionOutcome outcome = executionEngine.execute(context);
            if (active.fencedOut.get()) {
                log.info("Skipping DB write for already fenced-out jobId={} gen={}",
                        job.jobId(), job.executionGeneration());
            } else {
                persistOutcome(job, outcome);
            }
        } finally {
            timeoutTask.cancel(false);
            activeExecutions.remove(job.jobId(), active);
            claimedIndex.remove(job.jobId());
            // Clear interrupt status before returning thread to pool
            Thread.interrupted();
            MDC.remove("jobId");
            MDC.remove("workerId");
            MDC.remove("executionGeneration");
        }
    }

    private void persistOutcome(ClaimedJob job, JobExecutionEngine.ExecutionOutcome outcome) {
        JobResult result = outcome.result();
        boolean accepted;
        switch (result.outcome()) {
            case SUCCESS -> {
                accepted = coordination.completeJob(
                        job.jobId(), props.workerId(), job.executionGeneration(), job.executionId(),
                        result.resultJson(), outcome.durationMs()
                );
                if (accepted) metrics.recordCompleted(job.jobType());
            }
            case CANCELLED -> {
                accepted = coordination.confirmCancelled(
                        job.jobId(), props.workerId(), job.executionGeneration(), job.executionId(), outcome.durationMs()
                );
                if (accepted) metrics.recordCancelled();
            }
            case TIMED_OUT -> {
                if (job.retryCount() < job.maxRetries()) {
                    Duration delay = retryPolicy.nextDelay(job.attemptNumber(), () -> ThreadLocalRandom.current().nextDouble());
                    Instant nextAt = clock.instant().plus(delay);
                    accepted = coordination.scheduleRetry(
                            job.jobId(), props.workerId(), job.executionGeneration(), job.executionId(),
                            "EXECUTION_TIMEOUT", "TimeoutException",
                            "Exceeded timeout of " + job.executionTimeout().toMillis() + "ms",
                            nextAt, outcome.durationMs()
                    );
                    if (accepted) {
                        metrics.recordRetried();
                        metrics.recordFailed(job.jobType());
                    }
                } else {
                    accepted = coordination.moveToDeadLetter(
                            job.jobId(), props.workerId(), job.executionGeneration(), job.executionId(),
                            "EXECUTION_TIMEOUT_EXHAUSTED", "TimeoutException",
                            "Exceeded timeout and exhausted retries", true, outcome.durationMs(),
                            JobExecutionStatus.TIMED_OUT.name()
                    );
                    if (accepted) metrics.recordFailed(job.jobType());
                }
            }
            case FAILURE -> {
                if (result.retryable() && job.retryCount() < job.maxRetries()) {
                    Duration delay = retryPolicy.nextDelay(job.attemptNumber(), () -> ThreadLocalRandom.current().nextDouble());
                    Instant nextAt = clock.instant().plus(delay);
                    accepted = coordination.scheduleRetry(
                            job.jobId(), props.workerId(), job.executionGeneration(), job.executionId(),
                            result.errorCode(), result.errorClass(), result.errorMessage(),
                            nextAt, outcome.durationMs()
                    );
                    if (accepted) {
                        metrics.recordRetried();
                        metrics.recordFailed(job.jobType());
                    }
                } else {
                    accepted = coordination.moveToDeadLetter(
                            job.jobId(), props.workerId(), job.executionGeneration(), job.executionId(),
                            result.errorCode() != null ? result.errorCode() : "EXECUTION_FAILED",
                            result.errorClass(), result.errorMessage(), result.retryable(),
                            outcome.durationMs(), JobExecutionStatus.FAILED.name()
                    );
                    if (accepted) metrics.recordFailed(job.jobType());
                }
            }
            default -> accepted = false;
        }

        if (!accepted) {
            metrics.recordFencedOut();
            log.warn("FENCED_OUT: workerId={} jobId={} gen={} outcome={} discarded",
                    props.workerId(), job.jobId(), job.executionGeneration(), result.outcome());
        }
    }

    private void releaseUnstartedLease(UUID jobId) {
        ClaimedJob job = claimedIndex.remove(jobId);
        if (job == null) {
            return;
        }
        try {
            coordination.releaseUnstartedLease(job.jobId(), props.workerId(), job.executionGeneration(), job.executionId());
        } catch (RuntimeException e) {
            log.warn("Failed to eagerly release lease for jobId={}; reaper will recover after expiry: {}",
                    jobId, e.getMessage());
        }
    }

    private double readProcessOrSystemCpuLoad() {
        OperatingSystemMXBean os = ManagementFactory.getOperatingSystemMXBean();
        if (os instanceof com.sun.management.OperatingSystemMXBean sunOs) {
            double load = sunOs.getProcessCpuLoad();
            if (load >= 0.0) {
                return Math.round(load * 1000.0) / 10.0;
            }
        }
        return Math.max(0.0, os.getSystemLoadAverage());
    }

    private void cancelAllActiveForShutdown() {
        for (ActiveExecution exec : activeExecutions.values()) {
            exec.context.requestCancel(CancelReason.SHUTDOWN);
            exec.thread.interrupt();
        }
    }

    private void registerWorkerSafely() {
        String hostname = resolveHostname();
        int pid = (int) ProcessHandle.current().pid();
        coordination.registerWorker(new CoordinationRepository.WorkerRegistration(
                props.workerId(),
                hostname,
                pid,
                props.poolCoreSize(),
                props.poolMaxSize(),
                props.queueCapacity()
        ));
    }

    private String resolveHostname() {
        try {
            return InetAddress.getLocalHost().getHostName();
        } catch (Exception e) {
            return "unknown-host";
        }
    }

    @Override
    public void stop() {
        if (!running.compareAndSet(true, false)) {
            return;
        }
        log.info("Shutting down Chronos worker gracefully: id={}", props.workerId());
        if (!crashSimulated.get()) {
            try {
                coordination.updateWorkerStatus(props.workerId(), "DRAINING");
            } catch (RuntimeException e) {
                log.warn("Could not mark worker DRAINING: {}", e.getMessage());
            }
        }

        shutdownQuietly(claimerExecutor);

        // Grace-expiry callback inside ChronosWorkerPool signals cooperative cancellation before shutdownNow
        if (workerPool != null) {
            workerPool.gracefulShutdown();
        }

        shutdownQuietly(heartbeatExecutor);
        shutdownQuietly(timeoutExecutor);

        if (!crashSimulated.get()) {
            try {
                coordination.updateWorkerStatus(props.workerId(), "STOPPED");
            } catch (RuntimeException e) {
                log.warn("Could not mark worker STOPPED: {}", e.getMessage());
            }
        }
        log.info("Chronos worker stopped: id={}", props.workerId());
    }

    private void shutdownQuietly(ScheduledExecutorService executor) {
        if (executor == null) {
            return;
        }
        executor.shutdownNow();
        try {
            executor.awaitTermination(3, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public boolean isRunning() {
        return running.get();
    }

    @Override
    public int getPhase() {
        return Integer.MAX_VALUE - 100;
    }

    private record ActiveExecution(
            ClaimedJob job,
            JobContext context,
            Thread thread,
            ScheduledFuture<?> timeoutTask,
            AtomicBoolean fencedOut
    ) {
    }
}
