package io.chronos.concurrency;

import io.chronos.domain.model.Job;
import io.chronos.domain.model.JobPriority;
import io.chronos.domain.model.JobStatus;
import io.chronos.domain.policy.AgingPolicy;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

class ProducerConsumerPipelineTest {

    private Job newJob(JobPriority priority) {
        Instant now = Instant.now();
        return Job.builder()
                .id(UUID.randomUUID())
                .jobType("DATA_PROCESSING")
                .payloadJson("{}")
                .priority(priority)
                .status(JobStatus.QUEUED)
                .createdAt(now)
                .updatedAt(now)
                .scheduledAt(now)
                .availableAt(now)
                .maxRetries(3)
                .executionTimeout(Duration.ofSeconds(10))
                .idempotencyKey(UUID.randomUUID().toString())
                .requestHash("b".repeat(64))
                .build();
    }

    @Test
    @Timeout(10)
    void multipleProducersAndConsumersProcessEveryJobExactlyOnceInMemory() throws Exception {
        int producers = 3;
        int jobsPerProducer = 100;
        int total = producers * jobsPerProducer;

        Set<UUID> processed = ConcurrentHashMap.newKeySet();
        ChronosWorkerMetrics metrics = new ChronosWorkerMetrics();
        CountDownLatch allProcessed = new CountDownLatch(total);
        CountDownLatch start = new CountDownLatch(1);

        try (ProducerConsumerPipeline pipeline = new ProducerConsumerPipeline(
                16, 4, AgingPolicy.DEFAULT, Clock.systemUTC(), metrics,
                job -> {
                    processed.add(job.id());
                    allProcessed.countDown();
                }
        )) {
            pipeline.start();

            for (int p = 0; p < producers; p++) {
                final int idx = p;
                new Thread(() -> {
                    try {
                        start.await();
                        for (int i = 0; i < jobsPerProducer; i++) {
                            JobPriority priority = (idx == 0) ? JobPriority.HIGH : JobPriority.LOW;
                            pipeline.produceBlocking(newJob(priority));
                        }
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }).start();
            }

            start.countDown();
            assertThat(allProcessed.await(8, TimeUnit.SECONDS)).isTrue();
            assertThat(pipeline.awaitDrainAndStop(3, TimeUnit.SECONDS)).isTrue();
        }

        assertThat(processed).hasSize(total);
        assertThat(metrics.totalSubmitted()).isEqualTo(total);
        assertThat(metrics.totalCompleted()).isEqualTo(total);
        assertThat(metrics.currentlyExecuting()).isZero();
    }
}
