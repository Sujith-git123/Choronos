package io.chronos.worker;

import io.chronos.concurrency.ChronosWorkerMetrics;
import io.chronos.concurrency.ChronosWorkerPool;
import io.micrometer.core.instrument.FunctionCounter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;
import org.springframework.stereotype.Component;

/**
 * Exports real live worker pool and atomic metric values to Micrometer / Prometheus.
 * Uses only low-cardinality tags ({@code workerId}) — never {@code jobId}.
 */
@Component
public class WorkerMetricsBinder {

    public WorkerMetricsBinder(MeterRegistry registry, WorkerRuntimeService worker) {
        Tags tags = Tags.of("worker_id", worker.workerId());
        ChronosWorkerMetrics m = worker.metrics();

        Gauge.builder("chronos.worker.active_threads", worker, w -> {
            ChronosWorkerPool.PoolSnapshot s = w.poolSnapshot();
            return s == null ? 0 : s.activeThreads();
        }).tags(tags).description("Currently executing worker pool threads").register(registry);

        Gauge.builder("chronos.worker.queued_tasks", worker, w -> {
            ChronosWorkerPool.PoolSnapshot s = w.poolSnapshot();
            return s == null ? 0 : s.queuedTasks();
        }).tags(tags).description("Jobs buffered in worker bounded priority queue").register(registry);

        Gauge.builder("chronos.worker.available_capacity", worker, w -> {
            ChronosWorkerPool.PoolSnapshot s = w.poolSnapshot();
            return s == null ? 0 : s.availableCapacity();
        }).tags(tags).description("Remaining local bounded queue capacity").register(registry);

        Gauge.builder("chronos.worker.executing_jobs", m, ChronosWorkerMetrics::currentlyExecuting)
                .tags(tags).description("Exact in-flight job gauge").register(registry);

        FunctionCounter.builder("chronos.worker.jobs.submitted", m, ChronosWorkerMetrics::totalSubmitted)
                .tags(tags).register(registry);
        FunctionCounter.builder("chronos.worker.jobs.completed", m, ChronosWorkerMetrics::totalCompleted)
                .tags(tags).register(registry);
        FunctionCounter.builder("chronos.worker.jobs.failed", m, ChronosWorkerMetrics::totalFailed)
                .tags(tags).register(registry);
        FunctionCounter.builder("chronos.worker.jobs.retried", m, ChronosWorkerMetrics::totalRetried)
                .tags(tags).register(registry);
        FunctionCounter.builder("chronos.worker.jobs.rejected", m, ChronosWorkerMetrics::totalRejected)
                .tags(tags).register(registry);
        FunctionCounter.builder("chronos.worker.jobs.fenced_out", m, ChronosWorkerMetrics::totalFencedOut)
                .tags(tags).register(registry);
    }
}
