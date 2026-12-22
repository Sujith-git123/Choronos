package io.chronos.concurrency;

import io.chronos.domain.model.JobPriority;
import io.chronos.domain.policy.AgingPolicy;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class ChronosWorkerPoolTest {

    @Test
    @Timeout(10)
    void enforcesQueueSaturationBackpressureAndReleasesRejectedLeases() throws Exception {
        List<UUID> released = new CopyOnWriteArrayList<>();
        WorkerPoolConfig config = new WorkerPoolConfig(
                "test-bp", 1, 1, Duration.ofSeconds(10), 2, Duration.ofSeconds(5), Map.of()
        );
        ChronosWorkerMetrics metrics = new ChronosWorkerMetrics();
        CountDownLatch blockerEntered = new CountDownLatch(1);
        CountDownLatch releaseBlocker = new CountDownLatch(1);

        try (ChronosWorkerPool pool = new ChronosWorkerPool(config, AgingPolicy.DEFAULT, Clock.systemUTC(), metrics, released::add)) {
            Instant now = Instant.now();

            // 1 running + 2 queued = full capacity (3)
            assertThat(pool.submit(UUID.randomUUID(), "LONG_RUNNING", JobPriority.MEDIUM, now, () -> {
                blockerEntered.countDown();
                try {
                    releaseBlocker.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            })).isTrue();
            assertThat(blockerEntered.await(2, TimeUnit.SECONDS)).isTrue();

            assertThat(pool.submit(UUID.randomUUID(), "EMAIL_SIMULATION", JobPriority.LOW, now, () -> {})).isTrue();
            assertThat(pool.submit(UUID.randomUUID(), "EMAIL_SIMULATION", JobPriority.HIGH, now, () -> {})).isTrue();

            UUID overflowJob = UUID.randomUUID();
            assertThat(pool.submit(overflowJob, "EMAIL_SIMULATION", JobPriority.HIGH, now, () -> {})).isFalse();
            assertThat(pool.isClaimPaused()).isTrue();
            assertThat(released).containsExactly(overflowJob);
            assertThat(metrics.totalRejected()).isEqualTo(1L);

            releaseBlocker.countDown();
        }
    }

    @Test
    @Timeout(10)
    void enforcesPerJobTypeSemaphoreBulkhead() throws Exception {
        WorkerPoolConfig config = new WorkerPoolConfig(
                "test-bulkhead", 4, 4, Duration.ofSeconds(10), 16, Duration.ofSeconds(5),
                Map.of("IMAGE_PROCESSING", 2)
        );
        ChronosWorkerMetrics metrics = new ChronosWorkerMetrics();
        AtomicInteger active = new AtomicInteger();
        AtomicInteger maxObserved = new AtomicInteger();
        CountDownLatch allDone = new CountDownLatch(6);
        CountDownLatch gate = new CountDownLatch(1);
        CountDownLatch twoEntered = new CountDownLatch(2);

        try (ChronosWorkerPool pool = new ChronosWorkerPool(config, AgingPolicy.DEFAULT, Clock.systemUTC(), metrics, id -> {})) {
            Instant now = Instant.now();
            for (int i = 0; i < 6; i++) {
                pool.submit(UUID.randomUUID(), "IMAGE_PROCESSING", JobPriority.MEDIUM, now, () -> {
                    int current = active.incrementAndGet();
                    maxObserved.accumulateAndGet(current, Math::max);
                    twoEntered.countDown();
                    try {
                        gate.await(5, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    } finally {
                        active.decrementAndGet();
                        allDone.countDown();
                    }
                });
            }
            assertThat(twoEntered.await(2, TimeUnit.SECONDS)).isTrue();
            assertThat(maxObserved.get()).isLessThanOrEqualTo(2);
            gate.countDown();
            assertThat(allDone.await(5, TimeUnit.SECONDS)).isTrue();
        }

        assertThat(maxObserved.get()).isEqualTo(2);
        assertThat(metrics.completedForType("IMAGE_PROCESSING")).isEqualTo(6L);
    }

    @Test
    @Timeout(10)
    void gracefulShutdownCompletesInFlightAndReleasesUnstartedQueuedJobs() throws Exception {
        List<UUID> released = new CopyOnWriteArrayList<>();
        WorkerPoolConfig config = new WorkerPoolConfig(
                "test-shutdown", 1, 1, Duration.ofSeconds(10), 4, Duration.ofSeconds(5), Map.of()
        );
        ChronosWorkerMetrics metrics = new ChronosWorkerMetrics();
        CountDownLatch inFlightStarted = new CountDownLatch(1);
        CountDownLatch finishInFlight = new CountDownLatch(1);

        ChronosWorkerPool pool = new ChronosWorkerPool(config, AgingPolicy.DEFAULT, Clock.systemUTC(), metrics, released::add);
        Instant now = Instant.now();

        UUID runningId = UUID.randomUUID();
        UUID queuedId1 = UUID.randomUUID();
        UUID queuedId2 = UUID.randomUUID();

        pool.submit(runningId, "REPORT_GENERATION", JobPriority.HIGH, now, () -> {
            inFlightStarted.countDown();
            try {
                finishInFlight.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        assertThat(inFlightStarted.await(2, TimeUnit.SECONDS)).isTrue();

        pool.submit(queuedId1, "EMAIL_SIMULATION", JobPriority.MEDIUM, now, () -> {});
        pool.submit(queuedId2, "EMAIL_SIMULATION", JobPriority.LOW, now, () -> {});

        finishInFlight.countDown();
        ChronosWorkerPool.ShutdownReport report = pool.gracefulShutdown();

        assertThat(report.terminatedCleanly()).isTrue();
        assertThat(report.releasedQueuedJobs()).isEqualTo(2);
        assertThat(released).containsExactlyInAnyOrder(queuedId1, queuedId2);
        assertThat(metrics.completedForType("REPORT_GENERATION")).isEqualTo(1L);
    }
}
