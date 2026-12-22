package io.chronos.worker;

import io.chronos.coordination.ClaimedJob;
import io.chronos.coordination.CoordinationRepository;
import io.chronos.coordination.ExecutionToken;
import io.chronos.coordination.LeaseRenewalResult;
import io.chronos.coordination.ReapedLease;
import io.chronos.domain.model.JobPriority;
import io.chronos.execution.JobExecutionEngine;
import io.chronos.execution.JobHandlerRegistry;
import io.chronos.execution.handler.BuiltInHandlers;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class WorkerRuntimeServiceTest {

    private static WorkerProperties props(String workerId) {
        return new WorkerProperties(
                workerId, 2, 2, 8, 4, 30,
                200, 100, 5,
                15, 15, 200,
                1000, 60000, false, false, Map.of()
        );
    }

    private static ClaimedJob job(String type, String payloadJson, int retryCount, int maxRetries, Duration timeout, long gen) {
        return new ClaimedJob(
                UUID.randomUUID(),
                UUID.randomUUID(),
                type,
                payloadJson,
                JobPriority.HIGH,
                Instant.now(),
                retryCount,
                maxRetries,
                timeout,
                "idem-" + UUID.randomUUID(),
                gen,
                retryCount + 1,
                "worker-test",
                Instant.now().plusSeconds(30)
        );
    }

    private static final class FakeCoordination implements CoordinationRepository {
        final Deque<ClaimedJob> queue = new ArrayDeque<>();
        final Set<UUID> completed = ConcurrentHashMap.newKeySet();
        final Set<UUID> retried = ConcurrentHashMap.newKeySet();
        final Set<UUID> deadLettered = ConcurrentHashMap.newKeySet();
        final Set<UUID> cancelled = ConcurrentHashMap.newKeySet();
        final Set<UUID> released = ConcurrentHashMap.newKeySet();
        final Set<UUID> cancelRequested = ConcurrentHashMap.newKeySet();
        final Set<UUID> fencedTokens = ConcurrentHashMap.newKeySet();
        final List<String> statuses = new java.util.concurrent.CopyOnWriteArrayList<>();
        final AtomicInteger heartbeats = new AtomicInteger();
        volatile CountDownLatch outcomeLatch = new CountDownLatch(1);

        @Override public void registerWorker(WorkerRegistration registration) { statuses.add("ACTIVE"); }
        @Override public void updateWorkerStatus(String workerId, String status) { statuses.add(status); }
        @Override public void recordWorkerHeartbeat(String workerId, HeartbeatMetrics metrics) { heartbeats.incrementAndGet(); }

        @Override
        public synchronized List<ClaimedJob> claimBatch(String workerId, int batchSize, int leaseSeconds, int a, int b, int c) {
            List<ClaimedJob> out = new java.util.ArrayList<>();
            while (out.size() < batchSize && !queue.isEmpty()) {
                out.add(queue.poll());
            }
            return out;
        }

        @Override
        public LeaseRenewalResult renewLeases(String workerId, List<ExecutionToken> activeTokens, int leaseSeconds) {
            Set<UUID> renewed = new HashSet<>();
            Set<UUID> cancel = new HashSet<>();
            Set<UUID> fenced = new HashSet<>();
            for (ExecutionToken t : activeTokens) {
                if (fencedTokens.contains(t.jobId())) {
                    fenced.add(t.jobId());
                } else {
                    renewed.add(t.jobId());
                    if (cancelRequested.contains(t.jobId())) {
                        cancel.add(t.jobId());
                    }
                }
            }
            return new LeaseRenewalResult(renewed, cancel, fenced);
        }

        @Override
        public boolean completeJob(UUID jobId, String workerId, long gen, UUID execId, String resultJson, long durationMs) {
            if (fencedTokens.contains(jobId)) {
                outcomeLatch.countDown();
                return false;
            }
            completed.add(jobId);
            outcomeLatch.countDown();
            return true;
        }

        @Override
        public boolean scheduleRetry(UUID jobId, String workerId, long gen, UUID execId, String code, String cls, String msg, Instant nextAt, long durationMs) {
            retried.add(jobId);
            outcomeLatch.countDown();
            return true;
        }

        @Override
        public boolean moveToDeadLetter(UUID jobId, String workerId, long gen, UUID execId, String code, String cls, String msg, boolean retryable, long durationMs, String execStatus) {
            deadLettered.add(jobId);
            outcomeLatch.countDown();
            return true;
        }

        @Override
        public boolean confirmCancelled(UUID jobId, String workerId, long gen, UUID execId, long durationMs) {
            if (fencedTokens.contains(jobId)) {
                outcomeLatch.countDown();
                return false;
            }
            cancelled.add(jobId);
            outcomeLatch.countDown();
            return true;
        }

        @Override
        public boolean releaseUnstartedLease(UUID jobId, String workerId, long gen, UUID execId) {
            released.add(jobId);
            return true;
        }

        @Override public List<ReapedLease> reapExpiredLeases(int batchSize, int staleSeconds) { return List.of(); }
        @Override public int markStaleWorkersDead(int staleSeconds) { return 0; }
    }

    @Test
    @Timeout(10)
    void claimsExecutesCompletesRetriesAndRoutesDeadLetter() throws Exception {
        FakeCoordination coord = new FakeCoordination();
        coord.outcomeLatch = new CountDownLatch(3); // ok, retry, dlq (stale may skip DB write after heartbeat fencing)

        ClaimedJob ok = job("EMAIL_SIMULATION", "{\"to\":\"a@b.com\",\"simulateDelayMs\":0}", 0, 3, Duration.ofSeconds(5), 1);
        ClaimedJob retry = job("RANDOM_FAILURE", "{\"failureProbability\":1.0,\"retryableProbability\":1.0,\"seed\":1}", 0, 3, Duration.ofSeconds(5), 1);
        ClaimedJob dlq = job("RANDOM_FAILURE", "{\"failureProbability\":1.0,\"retryableProbability\":0.0,\"seed\":1}", 0, 3, Duration.ofSeconds(5), 1);
        ClaimedJob stale = job("DATA_PROCESSING", "{\"records\":100}", 0, 3, Duration.ofSeconds(5), 1);
        coord.fencedTokens.add(stale.jobId());

        coord.queue.addAll(List.of(ok, retry, dlq, stale));

        JobExecutionEngine engine = new JobExecutionEngine(new JobHandlerRegistry(BuiltInHandlers.all()));
        WorkerRuntimeService worker = new WorkerRuntimeService(props("w-1"), coord, engine, Clock.systemUTC());
        worker.start();
        try {
            assertThat(coord.outcomeLatch.await(6, TimeUnit.SECONDS)).isTrue();
            assertThat(coord.completed).containsExactly(ok.jobId());
            assertThat(coord.retried).containsExactly(retry.jobId());
            assertThat(coord.deadLettered).containsExactly(dlq.jobId());
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
            while (worker.metrics().totalFencedOut() == 0 && System.nanoTime() < deadline) {
                Thread.onSpinWait();
            }
            assertThat(worker.metrics().totalFencedOut()).isGreaterThanOrEqualTo(1L);
            assertThat(worker.metrics().totalCompleted()).isEqualTo(1L);
            assertThat(worker.metrics().totalFailed()).isEqualTo(2L);
        } finally {
            worker.stop();
        }
        assertThat(coord.statuses).containsExactly("ACTIVE", "DRAINING", "STOPPED");
    }

    @Test
    @Timeout(10)
    void enforcesTimeoutAndHeartbeatCancellationCooperatively() throws Exception {
        FakeCoordination coord = new FakeCoordination();
        coord.outcomeLatch = new CountDownLatch(2);

        ClaimedJob timedOut = job("LONG_RUNNING", "{\"steps\":50,\"stepDurationMs\":5000}", 0, 2, Duration.ofMillis(200), 1);
        ClaimedJob cancelled = job("LONG_RUNNING", "{\"steps\":50,\"stepDurationMs\":5000}", 0, 2, Duration.ofSeconds(10), 1);
        coord.cancelRequested.add(cancelled.jobId());

        coord.queue.addAll(List.of(timedOut, cancelled));

        JobExecutionEngine engine = new JobExecutionEngine(new JobHandlerRegistry(BuiltInHandlers.all()));
        WorkerRuntimeService worker = new WorkerRuntimeService(props("w-2"), coord, engine, Clock.systemUTC());
        worker.start();
        try {
            assertThat(coord.outcomeLatch.await(6, TimeUnit.SECONDS)).isTrue();
            assertThat(coord.retried).contains(timedOut.jobId()); // timeout with retries left schedules retry
            assertThat(coord.cancelled).contains(cancelled.jobId());
        } finally {
            worker.stop();
        }
    }
}
