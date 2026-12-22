package io.chronos.coordination;

import io.chronos.coordination.jdbc.JdbcCoordinationRepository;
import io.chronos.domain.model.JobStatus;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifies real PostgreSQL 16 distributed claiming ({@code FOR UPDATE SKIP LOCKED}),
 * pairwise {@code unnest()} lease renewal, expired lease reaping, and fencing tokens.
 * Automatically skipped when Docker is unavailable locally.
 */
@Testcontainers(disabledWithoutDocker = true)
class JdbcCoordinationIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    private static JdbcTemplate jdbc;
    private static JdbcCoordinationRepository repo;

    @BeforeAll
    static void init() {
        DriverManagerDataSource ds = new DriverManagerDataSource(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()
        );
        Flyway.configure().dataSource(ds).locations("classpath:db/migration").load().migrate();
        jdbc = new JdbcTemplate(ds);
        repo = new JdbcCoordinationRepository(
                new NamedParameterJdbcTemplate(ds),
                jdbc,
                new TransactionTemplate(new DataSourceTransactionManager(ds))
        );
    }

    @BeforeEach
    void clean() {
        jdbc.execute("TRUNCATE scheduler_events, dead_letter_jobs, job_dependencies, worker_heartbeats, job_executions, jobs, workers CASCADE");
        for (int i = 1; i <= 4; i++) {
            repo.registerWorker(new CoordinationRepository.WorkerRegistration("worker-" + i, "host-" + i, 100 + i, 2, 4, 16));
        }
    }

    private UUID insertQueuedJob(String priority) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO jobs (
                    id, job_type, payload, priority, status, idempotency_key, request_hash
                ) VALUES (?, 'EMAIL_SIMULATION', '{}'::jsonb, ?, 'QUEUED', ?, ?)
                """, id, priority, "idem-" + id, "a".repeat(64));
        return id;
    }

    @Test
    @Timeout(15)
    void competingWorkersNeverClaimSameValidLease() throws Exception {
        int jobCount = 40;
        for (int i = 0; i < jobCount; i++) {
            insertQueuedJob(i % 2 == 0 ? "HIGH" : "LOW");
        }

        Set<UUID> claimedUnique = ConcurrentHashMap.newKeySet();
        List<UUID> allClaimed = new ArrayList<>();
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(4);

        try (ExecutorService pool = Executors.newFixedThreadPool(4)) {
            for (int w = 1; w <= 4; w++) {
                String workerId = "worker-" + w;
                pool.submit(() -> {
                    try {
                        start.await();
                        while (true) {
                            List<ClaimedJob> batch = repo.claimBatch(workerId, 5, 30, 15, 15, 200);
                            if (batch.isEmpty()) break;
                            for (ClaimedJob job : batch) {
                                claimedUnique.add(job.jobId());
                                synchronized (allClaimed) {
                                    allClaimed.add(job.jobId());
                                }
                            }
                        }
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    } finally {
                        done.countDown();
                    }
                });
            }
            start.countDown();
            assertThat(done.await(10, TimeUnit.SECONDS)).isTrue();
        }

        assertThat(allClaimed).hasSize(jobCount);
        assertThat(claimedUnique).hasSize(jobCount);
    }

    @Test
    void expiredLeaseIsReapedAndStaleWorkerCompletionIsFencedOut() {
        UUID jobId = insertQueuedJob("HIGH");

        ClaimedJob attempt1 = repo.claimBatch("worker-1", 1, 30, 15, 15, 200).getFirst();
        assertThat(attempt1.executionGeneration()).isEqualTo(1L);

        // Force lease expiration
        jdbc.update("UPDATE jobs SET lease_expires_at = now() - interval '5 seconds' WHERE id = ?", jobId);
        List<ReapedLease> reaped = repo.reapExpiredLeases(10, 30);
        assertThat(reaped).hasSize(1);
        assertThat(reaped.getFirst().newStatus()).isEqualTo(JobStatus.QUEUED);

        ClaimedJob attempt2 = repo.claimBatch("worker-2", 1, 30, 15, 15, 200).getFirst();
        assertThat(attempt2.executionGeneration()).isEqualTo(2L);

        // Stale worker-1 wakes up and tries to complete with gen=1 -> REJECTED!
        boolean staleAccepted = repo.completeJob(jobId, "worker-1", 1L, attempt1.executionId(), "{\"stale\":true}", 120L);
        assertThat(staleAccepted).isFalse();

        // Current owner worker-2 completes with gen=2 -> ACCEPTED!
        boolean validAccepted = repo.completeJob(jobId, "worker-2", 2L, attempt2.executionId(), "{\"ok\":true}", 50L);
        assertThat(validAccepted).isTrue();

        String status = jdbc.queryForObject("SELECT status FROM jobs WHERE id = ?", String.class, jobId);
        assertThat(status).isEqualTo("COMPLETED");
    }

    @Test
    void pairwiseHeartbeatRenewalDeliversCancelRequestedAndDetectsFencedTokens() {
        UUID job1 = insertQueuedJob("MEDIUM");
        UUID job2 = insertQueuedJob("MEDIUM");

        ClaimedJob c1 = repo.claimBatch("worker-1", 2, 30, 15, 15, 200).getFirst();
        ClaimedJob c2 = repo.claimBatch("worker-2", 1, 30, 15, 15, 200).stream().findFirst().orElse(null);

        // Mark job1 CANCEL_REQUESTED and simulate mismatched generation for job2
        jdbc.update("UPDATE jobs SET status = 'CANCEL_REQUESTED' WHERE id = ?", c1.jobId());
        UUID otherJobId = c1.jobId().equals(job1) ? job2 : job1;

        LeaseRenewalResult result = repo.renewLeases("worker-1", List.of(
                new ExecutionToken(c1.jobId(), c1.executionGeneration()),
                new ExecutionToken(otherJobId, 999L)
        ), 30);

        assertThat(result.cancelledJobIds()).containsExactly(c1.jobId());
        assertThat(result.fencedOutJobIds()).containsExactly(otherJobId);
        assertThat(c2).isNull();
    }
}
