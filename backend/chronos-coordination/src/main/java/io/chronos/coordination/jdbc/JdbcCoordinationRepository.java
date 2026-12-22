package io.chronos.coordination.jdbc;

import io.chronos.coordination.ClaimedJob;
import io.chronos.coordination.CoordinationRepository;
import io.chronos.coordination.ExecutionToken;
import io.chronos.coordination.LeaseRenewalResult;
import io.chronos.coordination.ReapedLease;
import io.chronos.domain.model.JobExecutionStatus;
import io.chronos.domain.model.JobPriority;
import io.chronos.domain.model.JobStatus;
import io.chronos.domain.model.SchedulerEventType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Array;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * PostgreSQL implementation of {@link CoordinationRepository} using explicit atomic SQL,
 * {@code FOR UPDATE SKIP LOCKED}, pairwise {@code unnest()} lease renewal, and fencing checks.
 */
public class JdbcCoordinationRepository implements CoordinationRepository {
    private static final Logger log = LoggerFactory.getLogger(JdbcCoordinationRepository.class);

    private final NamedParameterJdbcTemplate namedJdbc;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;

    public JdbcCoordinationRepository(
            NamedParameterJdbcTemplate namedJdbc,
            JdbcTemplate jdbc,
            TransactionTemplate tx
    ) {
        this.namedJdbc = Objects.requireNonNull(namedJdbc, "namedJdbc must not be null");
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc must not be null");
        this.tx = Objects.requireNonNull(tx, "tx must not be null");
    }

    @Override
    public void registerWorker(WorkerRegistration reg) {
        String sql = """
                INSERT INTO workers (
                    id, hostname, pid, status, pool_core_size, pool_max_size, queue_capacity,
                    last_heartbeat_at, registered_at
                ) VALUES (
                    :id, :hostname, :pid, 'ACTIVE', :core, :max, :queueCap, now(), now()
                )
                ON CONFLICT (id) DO UPDATE SET
                    hostname = EXCLUDED.hostname,
                    pid = EXCLUDED.pid,
                    status = 'ACTIVE',
                    pool_core_size = EXCLUDED.pool_core_size,
                    pool_max_size = EXCLUDED.pool_max_size,
                    queue_capacity = EXCLUDED.queue_capacity,
                    last_heartbeat_at = now(),
                    stopped_at = NULL,
                    draining_at = NULL,
                    version = workers.version + 1
                """;
        namedJdbc.update(sql, new MapSqlParameterSource()
                .addValue("id", reg.workerId())
                .addValue("hostname", reg.hostname())
                .addValue("pid", reg.pid())
                .addValue("core", reg.poolCoreSize())
                .addValue("max", reg.poolMaxSize())
                .addValue("queueCap", reg.queueCapacity()));

        insertEvent(null, reg.workerId(), SchedulerEventType.WORKER_REGISTERED, null, null, null,
                "Worker registered on " + reg.hostname() + " (pid=" + reg.pid() + ")");
    }

    @Override
    public void updateWorkerStatus(String workerId, String status) {
        String sql = """
                UPDATE workers
                SET status = :status,
                    draining_at = CASE WHEN :status = 'DRAINING' THEN now() ELSE draining_at END,
                    stopped_at = CASE WHEN :status = 'STOPPED' THEN now() ELSE stopped_at END,
                    last_heartbeat_at = now(),
                    version = version + 1
                WHERE id = :workerId
                """;
        namedJdbc.update(sql, new MapSqlParameterSource()
                .addValue("workerId", workerId)
                .addValue("status", status));

        SchedulerEventType eventType = switch (status) {
            case "DRAINING" -> SchedulerEventType.WORKER_DRAINING;
            case "STOPPED" -> SchedulerEventType.WORKER_STOPPED;
            case "DEAD" -> SchedulerEventType.WORKER_MARKED_DEAD;
            default -> null;
        };
        if (eventType != null) {
            insertEvent(null, workerId, eventType, null, null, null, "Worker transitioned to " + status);
        }
    }

    @Override
    public void recordWorkerHeartbeat(String workerId, HeartbeatMetrics metrics) {
        tx.executeWithoutResult(status -> {
            namedJdbc.update("""
                    UPDATE workers
                    SET active_threads = :active,
                        queued_tasks = :queued,
                        completed_tasks = :completed,
                        failed_tasks = :failed,
                        last_heartbeat_at = now(),
                        version = version + 1
                    WHERE id = :workerId
                    """, new MapSqlParameterSource()
                    .addValue("workerId", workerId)
                    .addValue("active", metrics.activeThreads())
                    .addValue("queued", metrics.queuedTasks())
                    .addValue("completed", metrics.completedTasks())
                    .addValue("failed", metrics.failedTasks()));

            namedJdbc.update("""
                    INSERT INTO worker_heartbeats (
                        worker_id, recorded_at, active_threads, queued_tasks,
                        completed_tasks, failed_tasks, cpu_usage_pct, memory_used_bytes, memory_max_bytes
                    ) VALUES (
                        :workerId, now(), :active, :queued,
                        :completed, :failed, :cpu, :memUsed, :memMax
                    )
                    """, new MapSqlParameterSource()
                    .addValue("workerId", workerId)
                    .addValue("active", metrics.activeThreads())
                    .addValue("queued", metrics.queuedTasks())
                    .addValue("completed", metrics.completedTasks())
                    .addValue("failed", metrics.failedTasks())
                    .addValue("cpu", metrics.cpuUsagePct())
                    .addValue("memUsed", metrics.memoryUsedBytes())
                    .addValue("memMax", metrics.memoryMaxBytes()));
        });
    }

    @Override
    public List<ClaimedJob> claimBatch(
            String workerId,
            int batchSize,
            int leaseSeconds,
            int agingIntervalSeconds,
            int agingBoost,
            int maxBoost
    ) {
        if (batchSize <= 0) {
            return List.of();
        }
        String claimSql = """
                WITH candidates AS (
                    SELECT j.id, j.status AS old_status
                    FROM jobs j
                    WHERE j.status IN ('QUEUED', 'RETRY_WAIT')
                      AND j.available_at <= now()
                      AND NOT EXISTS (
                          SELECT 1
                          FROM job_dependencies d
                          JOIN jobs dep ON dep.id = d.depends_on_job_id
                          WHERE d.job_id = j.id
                            AND dep.status <> 'COMPLETED'
                      )
                    ORDER BY (
                        CASE j.priority
                            WHEN 'HIGH'   THEN 100
                            WHEN 'MEDIUM' THEN 50
                            ELSE 10
                        END
                        + LEAST(
                            :maxBoost,
                            FLOOR(GREATEST(0, EXTRACT(EPOCH FROM (now() - j.available_at))) / :agingInterval)::int * :agingBoost
                        )
                    ) DESC,
                    j.available_at ASC,
                    j.created_at ASC
                    LIMIT :batchSize
                    FOR UPDATE OF j SKIP LOCKED
                )
                UPDATE jobs j
                SET status               = 'RUNNING',
                    worker_id            = :workerId,
                    execution_generation = j.execution_generation + 1,
                    started_at           = COALESCE(j.started_at, now()),
                    lease_expires_at     = now() + make_interval(secs => :leaseSeconds),
                    last_heartbeat_at    = now(),
                    updated_at           = now(),
                    version              = j.version + 1
                FROM candidates c
                WHERE j.id = c.id
                RETURNING j.id, c.old_status, j.job_type, j.payload::text, j.priority, j.available_at,
                          j.retry_count, j.max_retries, j.execution_timeout_ms,
                          j.idempotency_key, j.execution_generation, j.lease_expires_at
                """;

        return tx.execute(status -> {
            MapSqlParameterSource params = new MapSqlParameterSource()
                    .addValue("workerId", workerId)
                    .addValue("batchSize", batchSize)
                    .addValue("leaseSeconds", leaseSeconds)
                    .addValue("agingInterval", agingIntervalSeconds)
                    .addValue("agingBoost", agingBoost)
                    .addValue("maxBoost", maxBoost);

            List<JobStatus> fromStatuses = new ArrayList<>();
            List<ClaimedJob> claimed = namedJdbc.query(claimSql, params, (rs, rowNum) -> {
                fromStatuses.add(JobStatus.valueOf(rs.getString("old_status")));
                UUID jobId = rs.getObject("id", UUID.class);
                UUID execId = UUID.randomUUID();
                int retryCount = rs.getInt("retry_count");
                return new ClaimedJob(
                        jobId,
                        execId,
                        rs.getString("job_type"),
                        rs.getString("payload"),
                        JobPriority.valueOf(rs.getString("priority")),
                        rs.getTimestamp("available_at").toInstant(),
                        retryCount,
                        rs.getInt("max_retries"),
                        Duration.ofMillis(rs.getLong("execution_timeout_ms")),
                        rs.getString("idempotency_key"),
                        rs.getLong("execution_generation"),
                        retryCount + 1,
                        workerId,
                        rs.getTimestamp("lease_expires_at").toInstant()
                );
            });

            for (int i = 0; i < claimed.size(); i++) {
                ClaimedJob job = claimed.get(i);
                JobStatus previousStatus = fromStatuses.get(i);
                namedJdbc.update("""
                        INSERT INTO job_executions (
                            id, job_id, worker_id, execution_generation, attempt_number, status, started_at
                        ) VALUES (
                            :id, :jobId, :workerId, :gen, :attempt, 'RUNNING', now()
                        )
                        """, new MapSqlParameterSource()
                        .addValue("id", job.executionId())
                        .addValue("jobId", job.jobId())
                        .addValue("workerId", workerId)
                        .addValue("gen", job.executionGeneration())
                        .addValue("attempt", job.attemptNumber()));

                insertEvent(job.jobId(), workerId, SchedulerEventType.JOB_CLAIMED,
                        previousStatus, JobStatus.RUNNING, job.executionGeneration(),
                        "Claimed by " + workerId + " (gen=" + job.executionGeneration() + ")");
            }
            return claimed;
        });
    }

    @Override
    public LeaseRenewalResult renewLeases(String workerId, List<ExecutionToken> activeTokens, int leaseSeconds) {
        if (activeTokens == null || activeTokens.isEmpty()) {
            return new LeaseRenewalResult(Set.of(), Set.of(), Set.of());
        }

        UUID[] jobIds = activeTokens.stream().map(ExecutionToken::jobId).toArray(UUID[]::new);
        Long[] gens = activeTokens.stream().map(ExecutionToken::executionGeneration).toArray(Long[]::new);

        Map<UUID, String> returned = jdbc.execute((Connection conn) -> {
            Array uuidArray = conn.createArrayOf("uuid", jobIds);
            Array genArray = conn.createArrayOf("bigint", gens);
            String sql = """
                    UPDATE jobs j
                    SET lease_expires_at  = now() + make_interval(secs => ?),
                        last_heartbeat_at = now(),
                        updated_at        = now()
                    FROM unnest(?, ?) AS active(job_id, gen)
                    WHERE j.id                   = active.job_id
                      AND j.execution_generation = active.gen
                      AND j.worker_id            = ?
                      AND j.status IN ('RUNNING', 'CANCEL_REQUESTED')
                    RETURNING j.id, j.status
                    """;
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setInt(1, leaseSeconds);
                ps.setArray(2, uuidArray);
                ps.setArray(3, genArray);
                ps.setString(4, workerId);
                Map<UUID, String> map = new HashMap<>();
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        map.put(rs.getObject("id", UUID.class), rs.getString("status"));
                    }
                }
                return map;
            } finally {
                uuidArray.free();
                genArray.free();
            }
        });

        Set<UUID> renewed = new HashSet<>();
        Set<UUID> cancelled = new HashSet<>();
        Set<UUID> fencedOut = new HashSet<>();

        for (ExecutionToken token : activeTokens) {
            String status = returned == null ? null : returned.get(token.jobId());
            if (status == null) {
                fencedOut.add(token.jobId());
            } else if ("CANCEL_REQUESTED".equals(status)) {
                renewed.add(token.jobId());
                cancelled.add(token.jobId());
            } else {
                renewed.add(token.jobId());
            }
        }
        return new LeaseRenewalResult(renewed, cancelled, fencedOut);
    }

    @Override
    public boolean completeJob(
            UUID jobId,
            String workerId,
            long executionGeneration,
            UUID executionId,
            String resultJson,
            long durationMs
    ) {
        return Boolean.TRUE.equals(tx.execute(status -> {
            int updated = namedJdbc.update("""
                    UPDATE jobs
                    SET status           = 'COMPLETED',
                        completed_at     = now(),
                        lease_expires_at = NULL,
                        updated_at       = now(),
                        version          = version + 1
                    WHERE id                   = :jobId
                      AND worker_id            = :workerId
                      AND execution_generation = :gen
                      AND status IN ('RUNNING', 'CANCEL_REQUESTED')
                    """, new MapSqlParameterSource()
                    .addValue("jobId", jobId)
                    .addValue("workerId", workerId)
                    .addValue("gen", executionGeneration));

            if (updated == 0) {
                markExecutionFencedOut(executionId, durationMs, "Fenced out on completion (stale generation=" + executionGeneration + ")");
                insertEvent(jobId, workerId, SchedulerEventType.FENCED_OUT, null, null, executionGeneration,
                        "Stale completion rejected for worker " + workerId + " (gen=" + executionGeneration + ")");
                return false;
            }

            namedJdbc.update("""
                    UPDATE job_executions
                    SET status      = 'COMPLETED',
                        finished_at = now(),
                        duration_ms = :durationMs,
                        result      = CAST(:result AS jsonb)
                    WHERE id = :execId
                    """, new MapSqlParameterSource()
                    .addValue("execId", executionId)
                    .addValue("durationMs", durationMs)
                    .addValue("result", resultJson == null || resultJson.isBlank() ? "{}" : resultJson));

            insertEvent(jobId, workerId, SchedulerEventType.JOB_COMPLETED,
                    JobStatus.RUNNING, JobStatus.COMPLETED, executionGeneration,
                    "Completed in " + durationMs + "ms");
            return true;
        }));
    }

    @Override
    public boolean scheduleRetry(
            UUID jobId,
            String workerId,
            long executionGeneration,
            UUID executionId,
            String errorCode,
            String errorClass,
            String errorMessage,
            Instant nextAvailableAt,
            long durationMs
    ) {
        return Boolean.TRUE.equals(tx.execute(status -> {
            int updated = namedJdbc.update("""
                    UPDATE jobs
                    SET status             = 'RETRY_WAIT',
                        retry_count        = retry_count + 1,
                        worker_id          = NULL,
                        lease_expires_at   = NULL,
                        available_at       = :nextAvailableAt,
                        last_error_code    = :errorCode,
                        last_error_message = :errorMessage,
                        updated_at         = now(),
                        version            = version + 1
                    WHERE id                   = :jobId
                      AND worker_id            = :workerId
                      AND execution_generation = :gen
                      AND status IN ('RUNNING', 'CANCEL_REQUESTED')
                    """, new MapSqlParameterSource()
                    .addValue("jobId", jobId)
                    .addValue("workerId", workerId)
                    .addValue("gen", executionGeneration)
                    .addValue("nextAvailableAt", Timestamp.from(nextAvailableAt))
                    .addValue("errorCode", errorCode)
                    .addValue("errorMessage", errorMessage));

            if (updated == 0) {
                markExecutionFencedOut(executionId, durationMs, "Fenced out on retry scheduling");
                insertEvent(jobId, workerId, SchedulerEventType.FENCED_OUT, null, null, executionGeneration,
                        "Stale retry write rejected (gen=" + executionGeneration + ")");
                return false;
            }

            namedJdbc.update("""
                    UPDATE job_executions
                    SET status        = 'FAILED',
                        finished_at   = now(),
                        duration_ms   = :durationMs,
                        error_class   = :errorClass,
                        error_message = :errorMessage,
                        retryable     = true
                    WHERE id = :execId
                    """, new MapSqlParameterSource()
                    .addValue("execId", executionId)
                    .addValue("durationMs", durationMs)
                    .addValue("errorClass", errorClass)
                    .addValue("errorMessage", errorMessage));

            insertEvent(jobId, workerId, SchedulerEventType.JOB_RETRY_SCHEDULED,
                    JobStatus.RUNNING, JobStatus.RETRY_WAIT, executionGeneration,
                    "Scheduled retry at " + nextAvailableAt + " (" + errorCode + ")");
            return true;
        }));
    }

    @Override
    public boolean moveToDeadLetter(
            UUID jobId,
            String workerId,
            long executionGeneration,
            UUID executionId,
            String reasonCode,
            String errorClass,
            String errorMessage,
            boolean retryable,
            long durationMs,
            String executionStatus
    ) {
        return Boolean.TRUE.equals(tx.execute(status -> {
            // Atomically verify fence & move to FAILED first, then DEAD_LETTER inside same TX
            List<Map<String, Object>> failedRows = namedJdbc.queryForList("""
                    UPDATE jobs
                    SET status             = 'FAILED',
                        worker_id          = NULL,
                        lease_expires_at   = NULL,
                        last_error_code    = :reasonCode,
                        last_error_message = :errorMessage,
                        updated_at         = now(),
                        version            = version + 1
                    WHERE id                   = :jobId
                      AND worker_id            = :workerId
                      AND execution_generation = :gen
                      AND status IN ('RUNNING', 'CANCEL_REQUESTED')
                    RETURNING retry_count, payload::text AS payload_text
                    """, new MapSqlParameterSource()
                    .addValue("jobId", jobId)
                    .addValue("workerId", workerId)
                    .addValue("gen", executionGeneration)
                    .addValue("reasonCode", reasonCode)
                    .addValue("errorMessage", errorMessage));

            if (failedRows.isEmpty()) {
                markExecutionFencedOut(executionId, durationMs, "Fenced out on DLQ transition");
                insertEvent(jobId, workerId, SchedulerEventType.FENCED_OUT, null, null, executionGeneration,
                        "Stale failure write rejected (gen=" + executionGeneration + ")");
                return false;
            }

            int retryCount = ((Number) failedRows.getFirst().get("retry_count")).intValue();
            String payloadSnapshot = String.valueOf(failedRows.getFirst().get("payload_text"));

            namedJdbc.update("""
                    UPDATE job_executions
                    SET status        = :execStatus,
                        finished_at   = now(),
                        duration_ms   = :durationMs,
                        error_class   = :errorClass,
                        error_message = :errorMessage,
                        retryable     = :retryable
                    WHERE id = :execId
                    """, new MapSqlParameterSource()
                    .addValue("execId", executionId)
                    .addValue("execStatus", executionStatus != null ? executionStatus : JobExecutionStatus.FAILED.name())
                    .addValue("durationMs", durationMs)
                    .addValue("errorClass", errorClass)
                    .addValue("errorMessage", errorMessage)
                    .addValue("retryable", retryable));

            insertEvent(jobId, workerId, SchedulerEventType.JOB_FAILED,
                    JobStatus.RUNNING, JobStatus.FAILED, executionGeneration,
                    "Job failed permanently: " + reasonCode);

            namedJdbc.update("""
                    UPDATE jobs
                    SET status     = 'DEAD_LETTER',
                        updated_at = now(),
                        version    = version + 1
                    WHERE id = :jobId
                    """, new MapSqlParameterSource("jobId", jobId));

            namedJdbc.update("""
                    INSERT INTO dead_letter_jobs (
                        id, job_id, final_execution_id, reason_code, failure_reason,
                        last_error_class, retry_count, moved_at, payload_snapshot
                    ) VALUES (
                        :id, :jobId, :execId, :reasonCode, :failureReason,
                        :errorClass, :retryCount, now(), CAST(:payload AS jsonb)
                    )
                    ON CONFLICT (job_id) DO UPDATE SET
                        final_execution_id = EXCLUDED.final_execution_id,
                        reason_code = EXCLUDED.reason_code,
                        failure_reason = EXCLUDED.failure_reason,
                        last_error_class = EXCLUDED.last_error_class,
                        retry_count = EXCLUDED.retry_count,
                        moved_at = now(),
                        payload_snapshot = EXCLUDED.payload_snapshot
                    """, new MapSqlParameterSource()
                    .addValue("id", UUID.randomUUID())
                    .addValue("jobId", jobId)
                    .addValue("execId", executionId)
                    .addValue("reasonCode", reasonCode)
                    .addValue("failureReason", errorMessage == null ? reasonCode : errorMessage)
                    .addValue("errorClass", errorClass)
                    .addValue("retryCount", retryCount)
                    .addValue("payload", payloadSnapshot));

            insertEvent(jobId, workerId, SchedulerEventType.JOB_MOVED_TO_DLQ,
                    JobStatus.FAILED, JobStatus.DEAD_LETTER, executionGeneration,
                    "Moved to dead-letter queue (" + reasonCode + ")");
            return true;
        }));
    }

    @Override
    public boolean confirmCancelled(UUID jobId, String workerId, long executionGeneration, UUID executionId, long durationMs) {
        return Boolean.TRUE.equals(tx.execute(status -> {
            int updated = namedJdbc.update("""
                    UPDATE jobs
                    SET status           = 'CANCELLED',
                        completed_at     = now(),
                        lease_expires_at = NULL,
                        updated_at       = now(),
                        version          = version + 1
                    WHERE id                   = :jobId
                      AND worker_id            = :workerId
                      AND execution_generation = :gen
                      AND status IN ('RUNNING', 'CANCEL_REQUESTED')
                    """, new MapSqlParameterSource()
                    .addValue("jobId", jobId)
                    .addValue("workerId", workerId)
                    .addValue("gen", executionGeneration));

            if (updated == 0) {
                markExecutionFencedOut(executionId, durationMs, "Fenced out on cancel confirmation");
                return false;
            }

            namedJdbc.update("""
                    UPDATE job_executions
                    SET status      = 'CANCELLED',
                        finished_at = now(),
                        duration_ms = :durationMs
                    WHERE id = :execId
                    """, new MapSqlParameterSource()
                    .addValue("execId", executionId)
                    .addValue("durationMs", durationMs));

            insertEvent(jobId, workerId, SchedulerEventType.JOB_CANCELLED,
                    JobStatus.CANCEL_REQUESTED, JobStatus.CANCELLED, executionGeneration,
                    "Worker confirmed cooperative cancellation");
            return true;
        }));
    }

    @Override
    public boolean releaseUnstartedLease(UUID jobId, String workerId, long executionGeneration, UUID executionId) {
        return Boolean.TRUE.equals(tx.execute(status -> {
            int updated = namedJdbc.update("""
                    UPDATE jobs
                    SET status           = 'QUEUED',
                        worker_id        = NULL,
                        lease_expires_at = NULL,
                        updated_at       = now(),
                        version          = version + 1
                    WHERE id                   = :jobId
                      AND worker_id            = :workerId
                      AND execution_generation = :gen
                      AND status IN ('RUNNING', 'CANCEL_REQUESTED')
                    """, new MapSqlParameterSource()
                    .addValue("jobId", jobId)
                    .addValue("workerId", workerId)
                    .addValue("gen", executionGeneration));

            if (updated == 0) {
                return false;
            }

            namedJdbc.update("""
                    UPDATE job_executions
                    SET status      = 'ABANDONED',
                        finished_at = now(),
                        duration_ms = 0,
                        error_message = 'Released before execution (backpressure or graceful shutdown)'
                    WHERE id = :execId
                    """, new MapSqlParameterSource("execId", executionId));

            insertEvent(jobId, workerId, SchedulerEventType.JOB_QUEUED,
                    JobStatus.RUNNING, JobStatus.QUEUED, executionGeneration,
                    "Lease released before execution");
            return true;
        }));
    }

    @Override
    public List<ReapedLease> reapExpiredLeases(int reapBatchSize, int staleWorkerSeconds) {
        return tx.execute(status -> {
            markStaleWorkersDeadInternal(staleWorkerSeconds);

            String sql = """
                    WITH expired AS (
                        SELECT id, worker_id, execution_generation, retry_count, max_retries, status, payload::text AS payload_text
                        FROM jobs
                        WHERE status IN ('RUNNING', 'CANCEL_REQUESTED')
                          AND lease_expires_at < now()
                        ORDER BY lease_expires_at ASC
                        LIMIT :batchSize
                        FOR UPDATE SKIP LOCKED
                    )
                    UPDATE jobs j
                    SET status = CASE
                            WHEN e.status = 'CANCEL_REQUESTED' THEN 'CANCELLED'
                            WHEN e.retry_count < e.max_retries THEN 'QUEUED'
                            ELSE 'FAILED'
                        END,
                        retry_count = CASE
                            WHEN e.status = 'CANCEL_REQUESTED' THEN j.retry_count
                            WHEN e.retry_count < e.max_retries THEN j.retry_count + 1
                            ELSE j.retry_count
                        END,
                        worker_id          = NULL,
                        lease_expires_at   = NULL,
                        available_at       = now(),
                        completed_at       = CASE WHEN e.status = 'CANCEL_REQUESTED' THEN now() ELSE j.completed_at END,
                        last_error_code    = CASE WHEN e.status = 'CANCEL_REQUESTED' THEN NULL ELSE 'LEASE_EXPIRED' END,
                        last_error_message = CASE
                            WHEN e.status = 'CANCEL_REQUESTED' THEN 'Cancelled after lease expiration'
                            ELSE 'Worker lease expired before completion acknowledgement'
                        END,
                        updated_at         = now(),
                        version            = j.version + 1
                    FROM expired e
                    WHERE j.id = e.id
                    RETURNING j.id, e.worker_id AS old_worker_id, e.execution_generation AS old_gen,
                              j.status AS new_status, j.retry_count AS new_retry_count, e.payload_text
                    """;

            List<ReapedLease> reaped = new ArrayList<>();
            List<Map<String, Object>> rows = namedJdbc.queryForList(sql, new MapSqlParameterSource("batchSize", reapBatchSize));

            for (Map<String, Object> row : rows) {
                UUID jobId = (UUID) row.get("id");
                String oldWorkerId = (String) row.get("old_worker_id");
                long oldGen = ((Number) row.get("old_gen")).longValue();
                JobStatus newStatus = JobStatus.valueOf((String) row.get("new_status"));

                namedJdbc.update("""
                        UPDATE job_executions
                        SET status        = 'ABANDONED',
                            finished_at   = now(),
                            error_message = 'Lease expired before worker acknowledgement'
                        WHERE job_id = :jobId AND execution_generation = :oldGen AND status = 'RUNNING'
                        """, new MapSqlParameterSource()
                        .addValue("jobId", jobId)
                        .addValue("oldGen", oldGen));

                insertEvent(jobId, oldWorkerId, SchedulerEventType.LEASE_EXPIRED,
                        JobStatus.RUNNING, newStatus, oldGen,
                        "Reaped expired lease from " + oldWorkerId + " (gen=" + oldGen + ") -> " + newStatus);

                if (newStatus == JobStatus.FAILED) {
                    namedJdbc.update("UPDATE jobs SET status = 'DEAD_LETTER', updated_at = now(), version = version + 1 WHERE id = :jobId",
                            new MapSqlParameterSource("jobId", jobId));
                    namedJdbc.update("""
                            INSERT INTO dead_letter_jobs (
                                id, job_id, reason_code, failure_reason, retry_count, moved_at, payload_snapshot
                            ) VALUES (
                                :id, :jobId, 'LEASE_EXPIRED_EXHAUSTED',
                                'Worker lease expired and retry limit exhausted',
                                :retryCount, now(), CAST(:payload AS jsonb)
                            )
                            ON CONFLICT (job_id) DO NOTHING
                            """, new MapSqlParameterSource()
                            .addValue("id", UUID.randomUUID())
                            .addValue("jobId", jobId)
                            .addValue("retryCount", ((Number) row.get("new_retry_count")).intValue())
                            .addValue("payload", String.valueOf(row.get("payload_text"))));
                    insertEvent(jobId, oldWorkerId, SchedulerEventType.JOB_MOVED_TO_DLQ,
                            JobStatus.FAILED, JobStatus.DEAD_LETTER, oldGen,
                            "Exhausted retries after repeated lease expirations");
                    newStatus = JobStatus.DEAD_LETTER;
                }

                reaped.add(new ReapedLease(jobId, oldWorkerId, oldGen, newStatus));
            }
            if (!reaped.isEmpty()) {
                log.warn("Reaped {} expired job lease(s)", reaped.size());
            }
            return reaped;
        });
    }

    @Override
    public int markStaleWorkersDead(int staleWorkerSeconds) {
        Integer count = tx.execute(status -> markStaleWorkersDeadInternal(staleWorkerSeconds));
        return count == null ? 0 : count;
    }

    private int markStaleWorkersDeadInternal(int staleWorkerSeconds) {
        List<String> deadIds = namedJdbc.queryForList("""
                UPDATE workers
                SET status = 'DEAD', version = version + 1
                WHERE status IN ('STARTING', 'ACTIVE', 'DRAINING')
                  AND last_heartbeat_at < now() - make_interval(secs => :staleSecs)
                RETURNING id
                """, new MapSqlParameterSource("staleSecs", staleWorkerSeconds), String.class);

        for (String deadId : deadIds) {
            log.warn("Marked stale worker {} as DEAD (heartbeat older than {}s)", deadId, staleWorkerSeconds);
            insertEvent(null, deadId, SchedulerEventType.WORKER_MARKED_DEAD, null, null, null,
                    "Heartbeat stopped for > " + staleWorkerSeconds + "s");
        }
        return deadIds.size();
    }

    private void markExecutionFencedOut(UUID executionId, long durationMs, String message) {
        namedJdbc.update("""
                UPDATE job_executions
                SET status        = 'FENCED_OUT',
                    fenced_out    = true,
                    finished_at   = now(),
                    duration_ms   = :durationMs,
                    error_message = :message
                WHERE id = :execId AND status = 'RUNNING'
                """, new MapSqlParameterSource()
                .addValue("execId", executionId)
                .addValue("durationMs", durationMs)
                .addValue("message", message));
    }

    private void insertEvent(
            UUID jobId,
            String workerId,
            SchedulerEventType type,
            JobStatus from,
            JobStatus to,
            Long generation,
            String message
    ) {
        namedJdbc.update("""
                INSERT INTO scheduler_events (
                    job_id, worker_id, event_type, from_status, to_status, execution_generation, message, details, created_at
                ) VALUES (
                    :jobId, :workerId, :eventType, :fromStatus, :toStatus, :gen, :message, '{}'::jsonb, now()
                )
                """, new MapSqlParameterSource()
                .addValue("jobId", jobId)
                .addValue("workerId", workerId)
                .addValue("eventType", type.name())
                .addValue("fromStatus", from == null ? null : from.name())
                .addValue("toStatus", to == null ? null : to.name())
                .addValue("gen", generation)
                .addValue("message", message));
    }
}
