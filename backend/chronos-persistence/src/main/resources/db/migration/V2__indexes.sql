-- Chronos Phase 1: Partial and composite indexes optimized for claiming, reaping, and monitoring

CREATE INDEX idx_jobs_claimable
    ON jobs (available_at, priority, created_at)
    WHERE status IN ('QUEUED', 'RETRY_WAIT');

CREATE INDEX idx_jobs_lease_expiry
    ON jobs (lease_expires_at)
    WHERE status IN ('RUNNING', 'CANCEL_REQUESTED');

CREATE INDEX idx_jobs_status_created
    ON jobs (status, created_at DESC);

CREATE INDEX idx_jobs_type_status
    ON jobs (job_type, status, created_at DESC);

CREATE INDEX idx_jobs_worker_active
    ON jobs (worker_id)
    WHERE status IN ('RUNNING', 'CANCEL_REQUESTED');

CREATE INDEX idx_job_exec_job_started
    ON job_executions (job_id, started_at DESC);

CREATE INDEX idx_job_exec_finished_status
    ON job_executions (finished_at DESC, status);

CREATE INDEX idx_workers_status_hb
    ON workers (status, last_heartbeat_at);

CREATE INDEX idx_worker_hb_worker_time
    ON worker_heartbeats (worker_id, recorded_at DESC);

CREATE INDEX idx_job_dep_depends_on
    ON job_dependencies (depends_on_job_id);

CREATE INDEX idx_dlq_moved_at
    ON dead_letter_jobs (moved_at DESC);

CREATE INDEX idx_events_job_time
    ON scheduler_events (job_id, created_at ASC, id ASC);
