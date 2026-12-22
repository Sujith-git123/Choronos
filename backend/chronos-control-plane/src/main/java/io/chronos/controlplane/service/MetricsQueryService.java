package io.chronos.controlplane.service;

import io.chronos.domain.model.JobExecutionStatus;
import io.chronos.domain.model.JobStatus;
import io.chronos.domain.model.SchedulerEventType;
import io.chronos.persistence.entity.JobEntity;
import io.chronos.persistence.entity.JobExecutionEntity;
import io.chronos.persistence.entity.SchedulerEventEntity;
import io.chronos.persistence.entity.WorkerEntity;
import io.chronos.persistence.repository.DeadLetterJobJpaRepository;
import io.chronos.persistence.repository.JobExecutionJpaRepository;
import io.chronos.persistence.repository.JobJpaRepository;
import io.chronos.persistence.repository.SchedulerEventJpaRepository;
import io.chronos.persistence.repository.WorkerJpaRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Computes real operational monitoring metrics directly from persisted PostgreSQL records.
 * Never returns hardcoded or fabricated numbers.
 */
@Service
public class MetricsQueryService {
    private final JobJpaRepository jobRepository;
    private final JobExecutionJpaRepository executionRepository;
    private final WorkerJpaRepository workerRepository;
    private final SchedulerEventJpaRepository eventRepository;
    private final DeadLetterJobJpaRepository dlqRepository;
    private final Clock clock;

    public MetricsQueryService(
            JobJpaRepository jobRepository,
            JobExecutionJpaRepository executionRepository,
            WorkerJpaRepository workerRepository,
            SchedulerEventJpaRepository eventRepository,
            DeadLetterJobJpaRepository dlqRepository,
            Clock clock
    ) {
        this.jobRepository = jobRepository;
        this.executionRepository = executionRepository;
        this.workerRepository = workerRepository;
        this.eventRepository = eventRepository;
        this.dlqRepository = dlqRepository;
        this.clock = clock;
    }

    public record OverviewMetrics(
            long totalJobs,
            long queuedJobs,
            long runningJobs,
            long completedJobs,
            long failedJobs,
            long retryWaitJobs,
            long deadLetterJobs,
            long cancelledJobs,
            long activeWorkers,
            long totalWorkers,
            long queueDepth,
            double currentThroughputPerSec,
            double avgLatencyMs
    ) {
    }

    public record ThroughputBucket(
            Instant bucketStart,
            long submitted,
            long completed,
            long failed,
            long retried
    ) {
    }

    public record LatencyMetrics(
            int windowMinutes,
            long sampleCount,
            double avgMs,
            double p50Ms,
            double p95Ms,
            double p99Ms,
            long maxMs
    ) {
    }

    public record FailureMetrics(
            int windowMinutes,
            long totalExecutions,
            long failedExecutions,
            long timedOutExecutions,
            long fencedOutExecutions,
            long leaseExpiredEvents,
            long dlqTotal,
            double failureRatePct,
            double retryRatePct,
            Map<String, Long> failuresByErrorClass
    ) {
    }

    @Transactional(readOnly = true)
    public OverviewMetrics getOverview() {
        long queued = jobRepository.countByStatus(JobStatus.QUEUED);
        long retryWait = jobRepository.countByStatus(JobStatus.RETRY_WAIT);
        long running = jobRepository.countByStatus(JobStatus.RUNNING)
                + jobRepository.countByStatus(JobStatus.CANCEL_REQUESTED);
        long completed = jobRepository.countByStatus(JobStatus.COMPLETED);
        long failed = jobRepository.countByStatus(JobStatus.FAILED);
        long dlq = jobRepository.countByStatus(JobStatus.DEAD_LETTER);
        long cancelled = jobRepository.countByStatus(JobStatus.CANCELLED);
        long total = jobRepository.count();

        List<WorkerEntity> workers = workerRepository.findAll();
        long activeWorkers = workers.stream().filter(w -> "ACTIVE".equalsIgnoreCase(w.getStatus())).count();

        Instant oneMinAgo = clock.instant().minus(Duration.ofMinutes(1));
        List<JobExecutionEntity> recent = executionRepository.findByFinishedAtAfter(oneMinAgo);
        long completedLastMin = recent.stream().filter(e -> e.getStatus() == JobExecutionStatus.COMPLETED).count();
        double throughput = Math.round((completedLastMin / 60.0) * 100.0) / 100.0;

        double avgLatency = recent.stream()
                .filter(e -> e.getDurationMs() != null)
                .mapToLong(JobExecutionEntity::getDurationMs)
                .average()
                .orElse(0.0);

        return new OverviewMetrics(
                total, queued, running, completed, failed, retryWait, dlq, cancelled,
                activeWorkers, workers.size(), queued + retryWait, throughput,
                Math.round(avgLatency * 100.0) / 100.0
        );
    }

    @Transactional(readOnly = true)
    public List<ThroughputBucket> getThroughput(int windowMinutes, int bucketSeconds) {
        int safeWindow = Math.clamp(windowMinutes, 1, 1440);
        int safeBucket = Math.clamp(bucketSeconds, 10, 3600);
        Instant now = clock.instant();
        Instant start = now.minus(Duration.ofMinutes(safeWindow));

        long bucketMs = safeBucket * 1000L;
        long startBucket = (start.toEpochMilli() / bucketMs) * bucketMs;
        long endBucket = (now.toEpochMilli() / bucketMs) * bucketMs;

        Map<Long, long[]> buckets = new TreeMap<>();
        for (long ts = startBucket; ts <= endBucket; ts += bucketMs) {
            buckets.put(ts, new long[4]); // [submitted, completed, failed, retried]
        }

        for (JobEntity job : jobRepository.findByCreatedAtAfter(start)) {
            long key = (job.getCreatedAt().toEpochMilli() / bucketMs) * bucketMs;
            buckets.computeIfAbsent(key, k -> new long[4])[0]++;
        }

        for (JobExecutionEntity exec : executionRepository.findByFinishedAtAfter(start)) {
            if (exec.getFinishedAt() == null) continue;
            long key = (exec.getFinishedAt().toEpochMilli() / bucketMs) * bucketMs;
            long[] counts = buckets.computeIfAbsent(key, k -> new long[4]);
            if (exec.getStatus() == JobExecutionStatus.COMPLETED) {
                counts[1]++;
            } else if (exec.getStatus() == JobExecutionStatus.FAILED || exec.getStatus() == JobExecutionStatus.TIMED_OUT) {
                counts[2]++;
            }
        }

        for (SchedulerEventEntity event : eventRepository.findByCreatedAtAfter(start)) {
            if (event.getEventType() == SchedulerEventType.JOB_RETRY_SCHEDULED) {
                long key = (event.getCreatedAt().toEpochMilli() / bucketMs) * bucketMs;
                buckets.computeIfAbsent(key, k -> new long[4])[3]++;
            }
        }

        List<ThroughputBucket> result = new ArrayList<>(buckets.size());
        buckets.forEach((ts, c) -> result.add(new ThroughputBucket(Instant.ofEpochMilli(ts), c[0], c[1], c[2], c[3])));
        return result;
    }

    @Transactional(readOnly = true)
    public LatencyMetrics getLatency(int windowMinutes, String jobType) {
        int safeWindow = Math.clamp(windowMinutes, 1, 1440);
        Instant start = clock.instant().minus(Duration.ofMinutes(safeWindow));

        List<Long> durations = executionRepository.findByFinishedAtAfter(start).stream()
                .filter(e -> e.getDurationMs() != null)
                .filter(e -> {
                    if (jobType == null || jobType.isBlank()) return true;
                    return jobRepository.findById(e.getJobId())
                            .map(j -> jobType.equals(j.getJobType()))
                            .orElse(false);
                })
                .map(JobExecutionEntity::getDurationMs)
                .sorted()
                .toList();

        if (durations.isEmpty()) {
            return new LatencyMetrics(safeWindow, 0, 0.0, 0.0, 0.0, 0.0, 0L);
        }

        double avg = durations.stream().mapToLong(Long::longValue).average().orElse(0.0);
        return new LatencyMetrics(
                safeWindow,
                durations.size(),
                round2(avg),
                round2(percentile(durations, 0.50)),
                round2(percentile(durations, 0.95)),
                round2(percentile(durations, 0.99)),
                Collections.max(durations)
        );
    }

    @Transactional(readOnly = true)
    public FailureMetrics getFailures(int windowMinutes) {
        int safeWindow = Math.clamp(windowMinutes, 1, 1440);
        Instant start = clock.instant().minus(Duration.ofMinutes(safeWindow));

        List<JobExecutionEntity> execs = executionRepository.findByFinishedAtAfter(start);
        long total = execs.size();
        long failed = 0;
        long timedOut = 0;
        long fencedOut = 0;
        Map<String, Long> byErrorClass = new LinkedHashMap<>();

        for (JobExecutionEntity e : execs) {
            if (e.getStatus() == JobExecutionStatus.FAILED) {
                failed++;
                String key = (e.getErrorClass() == null || e.getErrorClass().isBlank()) ? "UnknownError" : e.getErrorClass();
                byErrorClass.merge(key, 1L, Long::sum);
            } else if (e.getStatus() == JobExecutionStatus.TIMED_OUT) {
                timedOut++;
                byErrorClass.merge("TimeoutException", 1L, Long::sum);
            }
            if (e.isFencedOut() || e.getStatus() == JobExecutionStatus.FENCED_OUT) {
                fencedOut++;
            }
        }

        List<SchedulerEventEntity> events = eventRepository.findByCreatedAtAfter(start);
        long leaseExpired = events.stream().filter(e -> e.getEventType() == SchedulerEventType.LEASE_EXPIRED).count();
        long retries = events.stream().filter(e -> e.getEventType() == SchedulerEventType.JOB_RETRY_SCHEDULED).count();

        double failRate = total == 0 ? 0.0 : round2(((failed + timedOut) * 100.0) / total);
        double retryRate = total == 0 ? 0.0 : round2((retries * 100.0) / total);

        return new FailureMetrics(
                safeWindow, total, failed, timedOut, fencedOut, leaseExpired,
                dlqRepository.count(), failRate, retryRate, byErrorClass
        );
    }

    private static double percentile(List<Long> sorted, double p) {
        if (sorted.isEmpty()) return 0.0;
        int idx = (int) Math.ceil(p * sorted.size()) - 1;
        return sorted.get(Math.clamp(idx, 0, sorted.size() - 1));
    }

    private static double round2(double value) {
        return Math.round(value * 100.0) / 100.0;
    }
}
