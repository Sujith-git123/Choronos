package io.chronos.benchmarks;

import io.chronos.concurrency.ChronosWorkerMetrics;
import io.chronos.concurrency.ChronosWorkerPool;
import io.chronos.concurrency.WorkerPoolConfig;
import io.chronos.domain.model.JobPriority;
import io.chronos.domain.policy.AgingPolicy;

import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Repeatable real benchmark harness measuring ChronosWorkerPool scaling (1/2/4/8/16 threads),
 * job volume sweeps (1,000 / 10,000 / 100,000), queue capacity trade-offs, and CPU/memory usage.
 * All outputs are measured live and written verbatim to CSV.
 */
public final class ThreadPoolBenchmarkRunner {

    private ThreadPoolBenchmarkRunner() {
    }

    public record RunResult(
            String suite,
            String config,
            int workers,
            int queueCapacity,
            int totalJobs,
            long rejected,
            double throughputJobsPerSec,
            double avgLatencyMs,
            double p95LatencyMs,
            double p99LatencyMs,
            double avgQueueWaitMs,
            double cpuTimeMs,
            double heapUsedMb
    ) {
        String toCsv() {
            return String.format("%s,%s,%d,%d,%d,%d,%.2f,%.3f,%.3f,%.3f,%.3f,%.1f,%.2f",
                    suite, config, workers, queueCapacity, totalJobs, rejected,
                    throughputJobsPerSec, avgLatencyMs, p95LatencyMs, p99LatencyMs,
                    avgQueueWaitMs, cpuTimeMs, heapUsedMb);
        }
    }

    public static void main(String[] args) throws Exception {
        String csvOut = args.length > 0 ? args[0] : "benchmarks/results/pool-results.csv";
        List<RunResult> results = new ArrayList<>();

        System.out.println("=== Chronos Worker Pool Experiments (Live Host Measurements) ===");
        System.out.printf("CPU cores: %d | Java: %s | OS: %s %s%n%n",
                Runtime.getRuntime().availableProcessors(),
                System.getProperty("java.version"),
                System.getProperty("os.name"),
                System.getProperty("os.arch"));

        // Warmup JIT
        runPoolExperiment("warmup", "warmup", 4, 256, 2_000, 100);

        // 1. Thread Pool Scaling (CPU-bound synthetic workload)
        for (int workers : new int[]{1, 2, 4, 8, 16}) {
            RunResult r = runPoolExperiment("thread_scaling_cpu", workers + "-workers", workers, 256, 4_000, 2000);
            results.add(r);
            print(r);
        }

        // 2. Volume Scaling (1k / 10k / 100k lightweight jobs)
        int poolSize = Math.max(4, Math.min(8, Runtime.getRuntime().availableProcessors()));
        for (int total : new int[]{1_000, 10_000, 100_000}) {
            RunResult r = runPoolExperiment("volume_scale", total + "-jobs", poolSize, 1024, total, 50);
            results.add(r);
            print(r);
        }

        // 3. Queue Capacity Comparison
        for (int cap : new int[]{32, 128, 512, 2048}) {
            RunResult r = runPoolExperiment("queue_capacity", "cap-" + cap, poolSize, cap, 10_000, 200);
            results.add(r);
            print(r);
        }

        // 4. Locking Strategy Comparison (warmed)
        System.out.println("\n=== Warmed Locking Strategy Comparison (8 threads x 200,000 ops) ===");
        List<String> lockLines = new ArrayList<>();
        lockLines.add("strategy,ops,elapsed_ms,ops_per_sec,actual");
        lockLines.add(benchLock("synchronized", 8, 200_000));
        lockLines.add(benchLock("AtomicInteger", 8, 200_000));
        lockLines.add(benchLock("ReentrantLock", 8, 200_000));
        lockLines.add(benchLock("LongAdder", 8, 200_000));
        lockLines.forEach(System.out::println);

        Path path = Path.of(csvOut);
        if (path.getParent() != null) {
            Files.createDirectories(path.getParent());
        }
        List<String> csv = new ArrayList<>();
        csv.add("suite,config,workers,queue_capacity,total_jobs,rejected,throughput_jobs_per_sec,avg_latency_ms,p95_latency_ms,p99_latency_ms,avg_queue_wait_ms,cpu_time_ms,heap_used_mb");
        results.forEach(r -> csv.add(r.toCsv()));
        Files.write(path, csv);

        Path lockPath = path.resolveSibling("locking-results.csv");
        Files.write(lockPath, lockLines);

        System.out.println("\nSaved results to " + path.toAbsolutePath());
        System.out.println("Saved locking results to " + lockPath.toAbsolutePath());
    }

    private static RunResult runPoolExperiment(
            String suite,
            String configName,
            int workers,
            int queueCapacity,
            int totalJobs,
            int workIterations
    ) throws Exception {
        WorkerPoolConfig config = new WorkerPoolConfig(
                "bench-" + workers, workers, workers, Duration.ofSeconds(30),
                queueCapacity, Duration.ofSeconds(30), Map.of()
        );
        ChronosWorkerMetrics metrics = new ChronosWorkerMetrics();
        long[] endToEndNanos = new long[totalJobs];
        long[] queueWaitNanos = new long[totalJobs];
        CountDownLatch done = new CountDownLatch(totalJobs);

        com.sun.management.OperatingSystemMXBean osBean =
                (com.sun.management.OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean();
        long cpuBefore = osBean.getProcessCpuTime();
        long startWall = System.nanoTime();

        JobPriority[] priorities = JobPriority.values();
        try (ChronosWorkerPool pool = new ChronosWorkerPool(
                config, AgingPolicy.DEFAULT, Clock.systemUTC(), metrics,
                id -> { /* retried immediately by submission loop below */ }
        )) {
            Instant base = Instant.now();
            for (int i = 0; i < totalJobs; i++) {
                final int idx = i;
                final long submittedAt = System.nanoTime();
                // Backpressure-aware retry loop if queue saturates
                while (!pool.submit(
                        UUID.randomUUID(),
                        "DATA_PROCESSING",
                        priorities[idx % priorities.length],
                        base,
                        () -> {
                            long startedAt = System.nanoTime();
                            queueWaitNanos[idx] = startedAt - submittedAt;
                            double acc = 0.0;
                            for (int k = 0; k < workIterations; k++) {
                                acc += Math.sin(k * 0.01);
                            }
                            if (acc == Double.NEGATIVE_INFINITY) {
                                System.out.print(acc);
                            }
                            endToEndNanos[idx] = System.nanoTime() - submittedAt;
                            done.countDown();
                        }
                )) {
                    Thread.onSpinWait();
                }
            }
            done.await(120, TimeUnit.SECONDS);
        }

        long wallNanos = Math.max(1L, System.nanoTime() - startWall);
        long cpuAfter = osBean.getProcessCpuTime();
        Runtime rt = Runtime.getRuntime();
        double heapMb = (rt.totalMemory() - rt.freeMemory()) / (1024.0 * 1024.0);

        Arrays.sort(endToEndNanos);
        double avgLatMs = Arrays.stream(endToEndNanos).average().orElse(0.0) / 1_000_000.0;
        double p95LatMs = percentile(endToEndNanos, 0.95) / 1_000_000.0;
        double p99LatMs = percentile(endToEndNanos, 0.99) / 1_000_000.0;
        double avgWaitMs = Arrays.stream(queueWaitNanos).average().orElse(0.0) / 1_000_000.0;
        double throughput = totalJobs / (wallNanos / 1_000_000_000.0);
        double cpuMs = (cpuAfter - cpuBefore) / 1_000_000.0;

        return new RunResult(suite, configName, workers, queueCapacity, totalJobs,
                metrics.totalRejected(), throughput, avgLatMs, p95LatMs, p99LatMs, avgWaitMs, cpuMs, heapMb);
    }

    private static String benchLock(String strategy, int threads, int perThread) throws InterruptedException {
        Object monitor = new Object();
        int[] plain = {0};
        AtomicInteger atomic = new AtomicInteger();
        ReentrantLock lock = new ReentrantLock();
        java.util.concurrent.atomic.LongAdder adder = new java.util.concurrent.atomic.LongAdder();

        Runnable inc = switch (strategy) {
            case "synchronized" -> () -> { synchronized (monitor) { plain[0]++; } };
            case "AtomicInteger" -> atomic::incrementAndGet;
            case "ReentrantLock" -> () -> { lock.lock(); try { plain[0]++; } finally { lock.unlock(); } };
            case "LongAdder" -> adder::increment;
            default -> throw new IllegalArgumentException(strategy);
        };

        // Quick warmup
        for (int i = 0; i < 10_000; i++) inc.run();
        plain[0] = 0;
        atomic.set(0);
        adder.reset();

        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threads);
        for (int t = 0; t < threads; t++) {
            new Thread(() -> {
                ready.countDown();
                try {
                    start.await();
                    for (int i = 0; i < perThread; i++) inc.run();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    done.countDown();
                }
            }).start();
        }
        ready.await(5, TimeUnit.SECONDS);
        long t0 = System.nanoTime();
        start.countDown();
        done.await(30, TimeUnit.SECONDS);
        long elapsedNanos = Math.max(1L, System.nanoTime() - t0);
        long ops = (long) threads * perThread;
        long actual = switch (strategy) {
            case "synchronized", "ReentrantLock" -> plain[0];
            case "AtomicInteger" -> atomic.get();
            case "LongAdder" -> adder.sum();
            default -> -1;
        };
        return String.format("%s,%d,%d,%.0f,%d", strategy, ops, elapsedNanos / 1_000_000L, ops / (elapsedNanos / 1_000_000_000.0), actual);
    }

    private static long percentile(long[] sorted, double p) {
        if (sorted.length == 0) return 0L;
        int idx = (int) Math.ceil(p * sorted.length) - 1;
        return sorted[Math.clamp(idx, 0, sorted.length - 1)];
    }

    private static void print(RunResult r) {
        System.out.printf("  [%-18s] %-12s workers=%2d cap=%4d jobs=%6d rej=%5d | %10.0f j/s | avg=%6.2fms p95=%6.2fms p99=%6.2fms wait=%6.2fms | cpu=%6.0fms heap=%5.1fMB%n",
                r.suite(), r.config(), r.workers(), r.queueCapacity(), r.totalJobs(), r.rejected(),
                r.throughputJobsPerSec(), r.avgLatencyMs(), r.p95LatencyMs(), r.p99LatencyMs(),
                r.avgQueueWaitMs(), r.cpuTimeMs(), r.heapUsedMb());
    }
}
