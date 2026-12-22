-- Chronos Phase 1: Initial normalized PostgreSQL 16 schema
-- Source of truth: docs/DATABASE_DESIGN.md

CREATE TABLE workers (
    id                 VARCHAR(128) PRIMARY KEY,
    hostname           VARCHAR(255) NOT NULL,
    pid                INTEGER      NOT NULL,
    status             VARCHAR(32)  NOT NULL
                       CHECK (status IN ('STARTING', 'ACTIVE', 'DRAINING', 'STOPPED', 'DEAD')),
    pool_core_size     INTEGER      NOT NULL CHECK (pool_core_size >= 1),
    pool_max_size      INTEGER      NOT NULL CHECK (pool_max_size >= pool_core_size),
    queue_capacity     INTEGER      NOT NULL CHECK (queue_capacity >= 1),
    active_threads     INTEGER      NOT NULL DEFAULT 0 CHECK (active_threads >= 0),
    queued_tasks       INTEGER      NOT NULL DEFAULT 0 CHECK (queued_tasks >= 0),
    completed_tasks    BIGINT       NOT NULL DEFAULT 0 CHECK (completed_tasks >= 0),
    failed_tasks       BIGINT       NOT NULL DEFAULT 0 CHECK (failed_tasks >= 0),
    last_heartbeat_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    registered_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    draining_at        TIMESTAMPTZ,
    stopped_at         TIMESTAMPTZ,
    metadata           JSONB        NOT NULL DEFAULT '{}'::jsonb,
    version            BIGINT       NOT NULL DEFAULT 0
);

CREATE TABLE jobs (
    id                    UUID         PRIMARY KEY,
    job_type              VARCHAR(100) NOT NULL,
    payload               JSONB        NOT NULL DEFAULT '{}'::jsonb,
    priority              VARCHAR(16)  NOT NULL
                          CHECK (priority IN ('HIGH', 'MEDIUM', 'LOW')),
    status                VARCHAR(24)  NOT NULL
                          CHECK (status IN (
                              'CREATED', 'QUEUED', 'RUNNING', 'COMPLETED',
                              'FAILED', 'RETRY_WAIT', 'CANCEL_REQUESTED',
                              'CANCELLED', 'DEAD_LETTER'
                          )),
    created_at            TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at            TIMESTAMPTZ  NOT NULL DEFAULT now(),
    scheduled_at          TIMESTAMPTZ  NOT NULL DEFAULT now(),
    available_at          TIMESTAMPTZ  NOT NULL DEFAULT now(),
    started_at            TIMESTAMPTZ,
    completed_at          TIMESTAMPTZ,
    retry_count           INTEGER      NOT NULL DEFAULT 0 CHECK (retry_count >= 0),
    max_retries           INTEGER      NOT NULL DEFAULT 3 CHECK (max_retries >= 0),
    worker_id             VARCHAR(128) REFERENCES workers(id),
    execution_timeout_ms  BIGINT       NOT NULL DEFAULT 30000 CHECK (execution_timeout_ms > 0),
    idempotency_key       VARCHAR(255) NOT NULL,
    request_hash          CHAR(64)     NOT NULL,
    execution_generation  BIGINT       NOT NULL DEFAULT 0 CHECK (execution_generation >= 0),
    lease_expires_at      TIMESTAMPTZ,
    last_heartbeat_at     TIMESTAMPTZ,
    cancel_requested_at   TIMESTAMPTZ,
    last_error_code       VARCHAR(64),
    last_error_message    TEXT,
    version               BIGINT       NOT NULL DEFAULT 0,

    CONSTRAINT uq_jobs_idempotency_key UNIQUE (idempotency_key),
    CONSTRAINT chk_jobs_lease_consistency CHECK (
        (status IN ('RUNNING', 'CANCEL_REQUESTED') AND worker_id IS NOT NULL AND lease_expires_at IS NOT NULL)
        OR (status NOT IN ('RUNNING', 'CANCEL_REQUESTED'))
    )
);

CREATE TABLE job_executions (
    id                    UUID         PRIMARY KEY,
    job_id                UUID         NOT NULL REFERENCES jobs(id),
    worker_id             VARCHAR(128) NOT NULL REFERENCES workers(id),
    execution_generation  BIGINT       NOT NULL,
    attempt_number        INTEGER      NOT NULL CHECK (attempt_number >= 1),
    status                VARCHAR(24)  NOT NULL
                          CHECK (status IN (
                              'RUNNING', 'COMPLETED', 'FAILED',
                              'TIMED_OUT', 'CANCELLED', 'ABANDONED', 'FENCED_OUT'
                          )),
    started_at            TIMESTAMPTZ  NOT NULL DEFAULT now(),
    finished_at           TIMESTAMPTZ,
    duration_ms           BIGINT       CHECK (duration_ms IS NULL OR duration_ms >= 0),
    result                JSONB,
    error_class           VARCHAR(255),
    error_message         TEXT,
    error_stacktrace      TEXT,
    retryable             BOOLEAN,
    fenced_out            BOOLEAN      NOT NULL DEFAULT false,

    CONSTRAINT uq_job_executions_job_gen UNIQUE (job_id, execution_generation)
);

CREATE TABLE worker_heartbeats (
    id                 BIGSERIAL    PRIMARY KEY,
    worker_id          VARCHAR(128) NOT NULL REFERENCES workers(id),
    recorded_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    active_threads     INTEGER      NOT NULL,
    queued_tasks       INTEGER      NOT NULL,
    completed_tasks    BIGINT       NOT NULL,
    failed_tasks       BIGINT       NOT NULL,
    cpu_usage_pct      DOUBLE PRECISION,
    memory_used_bytes  BIGINT,
    memory_max_bytes   BIGINT
);

CREATE TABLE job_dependencies (
    job_id             UUID        NOT NULL REFERENCES jobs(id),
    depends_on_job_id  UUID        NOT NULL REFERENCES jobs(id),
    created_at         TIMESTAMPTZ NOT NULL DEFAULT now(),

    PRIMARY KEY (job_id, depends_on_job_id),
    CONSTRAINT chk_job_dep_no_self_loop CHECK (job_id <> depends_on_job_id)
);

CREATE TABLE dead_letter_jobs (
    id                  UUID         PRIMARY KEY,
    job_id              UUID         NOT NULL UNIQUE REFERENCES jobs(id),
    final_execution_id  UUID         REFERENCES job_executions(id),
    reason_code         VARCHAR(64)  NOT NULL,
    failure_reason      TEXT         NOT NULL,
    last_error_class    VARCHAR(255),
    retry_count         INTEGER      NOT NULL,
    moved_at            TIMESTAMPTZ  NOT NULL DEFAULT now(),
    replayed_at         TIMESTAMPTZ,
    replay_count        INTEGER      NOT NULL DEFAULT 0 CHECK (replay_count >= 0),
    replayed_by         VARCHAR(128),
    payload_snapshot    JSONB        NOT NULL
);

CREATE TABLE scheduler_events (
    id                    BIGSERIAL    PRIMARY KEY,
    job_id                UUID         REFERENCES jobs(id),
    worker_id             VARCHAR(128) REFERENCES workers(id),
    event_type            VARCHAR(48)  NOT NULL,
    from_status           VARCHAR(24),
    to_status             VARCHAR(24),
    execution_generation  BIGINT,
    message               TEXT         NOT NULL,
    details               JSONB        NOT NULL DEFAULT '{}'::jsonb,
    created_at            TIMESTAMPTZ  NOT NULL DEFAULT now()
);
