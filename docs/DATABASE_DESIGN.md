# Chronos — Database Design

> **Engine:** PostgreSQL 16  
> **Migration Tool:** Flyway (`backend/chronos-persistence/src/main/resources/db/migration/`)  
> **Critical Path Access:** Named-parameter JDBC / native SQL for atomic claiming, lease renewal, and fenced updates. JPA is used only for non-contended CRUD and read projections.

---

## 1. Entity-Relationship Diagram

```mermaid
erDiagram
    WORKERS ||--o{ JOBS : "currently leases"
    WORKERS ||--o{ JOB_EXECUTIONS : "executes"
    WORKERS ||--o{ WORKER_HEARTBEATS : "emits"
    WORKERS ||--o{ SCHEDULER_EVENTS : "involved in"

    JOBS ||--o{ JOB_EXECUTIONS : "has attempts"
    JOBS ||--o| DEAD_LETTER_JOBS : "archived to"
    JOBS ||--o{ SCHEDULER_EVENTS : "emits audit trail"
    JOBS ||--o{ JOB_DEPENDENCIES : "depends on"
    JOBS ||--o{ JOB_DEPENDENCIES : "blocks"
    JOB_EXECUTIONS ||--o| DEAD_LETTER_JOBS : "final failure"

    JOBS {
        uuid id PK
        varchar job_type
        jsonb payload
        varchar priority
        varchar status
        timestamptz created_at
        timestamptz updated_at
        timestamptz scheduled_at
        timestamptz available_at
        timestamptz started_at
        timestamptz completed_at
        int retry_count
        int max_retries
        varchar worker_id FK
        bigint execution_timeout_ms
        varchar idempotency_key UK
        char request_hash
        bigint execution_generation
        timestamptz lease_expires_at
        timestamptz last_heartbeat_at
        timestamptz cancel_requested_at
        varchar last_error_code
        text last_error_message
        bigint version
    }

    JOB_EXECUTIONS {
        uuid id PK
        uuid job_id FK
        varchar worker_id FK
        bigint execution_generation
        int attempt_number
        varchar status
        timestamptz started_at
        timestamptz finished_at
        bigint duration_ms
        jsonb result
        varchar error_class
        text error_message
        text error_stacktrace
        boolean retryable
        boolean fenced_out
    }

    WORKERS {
        varchar id PK
        varchar hostname
        int pid
        varchar status
        int pool_core_size
        int pool_max_size
        int queue_capacity
        int active_threads
        int queued_tasks
        bigint completed_tasks
        bigint failed_tasks
        timestamptz last_heartbeat_at
        timestamptz registered_at
        timestamptz draining_at
        timestamptz stopped_at
        jsonb metadata
        bigint version
    }

    WORKER_HEARTBEATS {
        bigserial id PK
        varchar worker_id FK
        timestamptz recorded_at
        int active_threads
        int queued_tasks
        bigint completed_tasks
        bigint failed_tasks
        double cpu_usage_pct
        bigint memory_used_bytes
        bigint memory_max_bytes
    }

    JOB_DEPENDENCIES {
        uuid job_id PK,FK
        uuid depends_on_job_id PK,FK
        timestamptz created_at
    }

    DEAD_LETTER_JOBS {
        uuid id PK
        uuid job_id FK,UK
        uuid final_execution_id FK
        varchar reason_code
        text failure_reason
        varchar last_error_class
        int retry_count
        timestamptz moved_at
        timestamptz replayed_at
        int replay_count
        varchar replayed_by
        jsonb payload_snapshot
    }

    SCHEDULER_EVENTS {
        bigserial id PK
        uuid job_id FK
        varchar worker_id FK
        varchar event_type
        varchar from_status
        varchar to_status
        bigint execution_generation
        text message
        jsonb details
        timestamptz created_at
    }
```

---

## 2. Table Definitions (Normalized DDL)

### 2.1 `workers`

Tracks every registered worker process in the execution plane.

```sql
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
```

### 2.2 `jobs`

Authoritative state table for all scheduled, active, completed, cancelled, and dead-lettered jobs.

```sql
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
```

### 2.3 `job_executions`

Per-attempt execution ledger. Every claim creates a row tied to the job's unique `execution_generation`.

```sql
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
```

### 2.4 `worker_heartbeats`

Append-only heartbeat samples used for historical utilization charts and crash forensics.

```sql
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
```

### 2.5 `job_dependencies`

Models optional DAG prerequisites (`job_id` cannot be claimed until every `depends_on_job_id` is `COMPLETED`).

```sql
CREATE TABLE job_dependencies (
    job_id             UUID        NOT NULL REFERENCES jobs(id),
    depends_on_job_id  UUID        NOT NULL REFERENCES jobs(id),
    created_at         TIMESTAMPTZ NOT NULL DEFAULT now(),

    PRIMARY KEY (job_id, depends_on_job_id),
    CONSTRAINT chk_job_dep_no_self_loop CHECK (job_id <> depends_on_job_id)
);
```

> **Cycle Prevention Note:** Multi-hop cycles are rejected at submission time in `JobManagementService` using DFS validation when `dependencies` are supplied (DAG invariant).

### 2.6 `dead_letter_jobs`

Stores permanently failed jobs with failure snapshot and operator replay metadata.

```sql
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
```

### 2.7 `scheduler_events`

Immutable timeline/audit log backing the Job Details execution timeline and post-mortem debugging.

```sql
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
```

---

## 3. Index Strategy

Every index is tied to a specific hot query to avoid write amplification while keeping claiming sub-millisecond.

| Index | Definition | Purpose |
|---|---|---|
| `idx_jobs_claimable` | `CREATE INDEX idx_jobs_claimable ON jobs (available_at, priority, created_at) WHERE status IN ('QUEUED', 'RETRY_WAIT')` | **Partial index** for claiming: stays tiny even with 10M completed jobs. |
| `idx_jobs_lease_expiry` | `CREATE INDEX idx_jobs_lease_expiry ON jobs (lease_expires_at) WHERE status IN ('RUNNING', 'CANCEL_REQUESTED')` | Partial index for `LeaseReaper` scan. |
| `idx_jobs_status_created` | `CREATE INDEX idx_jobs_status_created ON jobs (status, created_at DESC)` | Job Explorer filtered pagination. |
| `idx_jobs_type_status` | `CREATE INDEX idx_jobs_type_status ON jobs (job_type, status, created_at DESC)` | Job Explorer multi-facet filters & metrics breakdown. |
| `idx_jobs_worker_active` | `CREATE INDEX idx_jobs_worker_active ON jobs (worker_id) WHERE status IN ('RUNNING', 'CANCEL_REQUESTED')` | Worker detail view & graceful drain lookup. |
| `idx_job_exec_job_started` | `CREATE INDEX idx_job_exec_job_started ON job_executions (job_id, started_at DESC)` | Execution history per job. |
| `idx_job_exec_finished_status` | `CREATE INDEX idx_job_exec_finished_status ON job_executions (finished_at DESC, status)` | Throughput / latency / failure percentile windows. |
| `idx_workers_status_hb` | `CREATE INDEX idx_workers_status_hb ON workers (status, last_heartbeat_at)` | Stale worker detection. |
| `idx_worker_hb_worker_time` | `CREATE INDEX idx_worker_hb_worker_time ON worker_heartbeats (worker_id, recorded_at DESC)` | Worker telemetry charts & retention pruning. |
| `idx_job_dep_depends_on` | `CREATE INDEX idx_job_dep_depends_on ON job_dependencies (depends_on_job_id)` | Reverse lookup to unblock dependent jobs. |
| `idx_dlq_moved_at` | `CREATE INDEX idx_dlq_moved_at ON dead_letter_jobs (moved_at DESC)` | DLQ inspection pagination. |
| `idx_events_job_time` | `CREATE INDEX idx_events_job_time ON scheduler_events (job_id, created_at ASC, id ASC)` | Job Details execution timeline. |

---

## 4. Critical Atomic SQL Patterns

### 4.1 Atomic Job Claiming with Priority, Anti-Starvation Aging & Fencing

```sql
WITH candidates AS (
    SELECT j.id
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
            200,
            FLOOR(EXTRACT(EPOCH FROM (now() - j.available_at)) / :agingIntervalSeconds)::int * :agingBoost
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
RETURNING j.*;
```

In the **same transaction**, the worker inserts one `job_executions` row per returned job and one `scheduler_events` row (`JOB_CLAIMED`, `execution_generation = j.execution_generation`).

> **Why `ORDER BY` + `FOR UPDATE SKIP LOCKED` is safe:** Concurrent claimers lock disjoint subsets of rows in `candidates`. Even if two transactions compute the same aging score, only one acquires the row lock; the other skips straight to the next eligible row with zero blocking.  
> **Note:** On large queues (100k+ queued jobs), sorting all ready rows can become CPU-bound; Phase 7 benchmarks this query explicitly and evaluates priority-banded indexes / candidate window pre-filtering (`LIMIT :windowSize`).

### 4.2 Fenced Completion Update

```sql
UPDATE jobs
SET status            = 'COMPLETED',
    completed_at      = now(),
    lease_expires_at  = NULL,
    updated_at        = now(),
    version           = version + 1
WHERE id                   = :jobId
  AND worker_id            = :workerId
  AND execution_generation = :executionGeneration
  AND status IN ('RUNNING', 'CANCEL_REQUESTED');
```

- **Row count = 1:** Authoritative completion. Update corresponding `job_executions` row to `COMPLETED`, append `JOB_COMPLETED` event, commit.
- **Row count = 0:** Worker is **fenced out** (lease expired and job was reclaimed, or already terminated). Worker marks its local outcome as `FENCED_OUT` (updating only its own `job_executions` row where `status = 'RUNNING'` and `fenced_out = true`) without touching `jobs`.

### 4.3 Heartbeat Batch Lease Renewal

```sql
UPDATE jobs j
SET lease_expires_at  = now() + make_interval(secs => :leaseSeconds),
    last_heartbeat_at = now(),
    updated_at        = now()
FROM unnest(:activeJobIds::uuid[], :activeGenerations::bigint[]) AS active(job_id, gen)
WHERE j.id                   = active.job_id
  AND j.execution_generation = active.gen
  AND j.worker_id            = :workerId
  AND j.status IN ('RUNNING', 'CANCEL_REQUESTED')
RETURNING j.id, j.status;
```

Using `unnest(...)` matches each `(job_id, execution_generation)` pair **exactly** (avoiding the Cartesian-product bug of separate `ANY()` predicates).  
Returning `j.status` also delivers **piggybacked cooperative cancellation signals**: any returned row with `status = 'CANCEL_REQUESTED'` immediately sets the local `JobContext` cancel flag and interrupts the handler thread.

### 4.4 Lease Expiration Reaper

```sql
WITH expired AS (
    SELECT id, worker_id, execution_generation, retry_count, max_retries, status
    FROM jobs
    WHERE status IN ('RUNNING', 'CANCEL_REQUESTED')
      AND lease_expires_at < now()
    ORDER BY lease_expires_at ASC
    LIMIT :reapBatchSize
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
        ELSE j.retry_count + 1
    END,
    worker_id        = NULL,
    lease_expires_at = NULL,
    available_at     = now(),
    completed_at     = CASE WHEN e.status = 'CANCEL_REQUESTED' THEN now() ELSE j.completed_at END,
    last_error_code  = CASE WHEN e.status = 'CANCEL_REQUESTED' THEN NULL ELSE 'LEASE_EXPIRED' END,
    last_error_message = CASE
        WHEN e.status = 'CANCEL_REQUESTED' THEN 'Cancelled after lease expiration'
        ELSE 'Worker lease expired before completion acknowledgement'
    END,
    updated_at       = now(),
    version          = j.version + 1
FROM expired e
WHERE j.id = e.id
RETURNING j.id, e.worker_id AS old_worker_id, e.execution_generation AS old_gen, j.status AS new_status;
```

Any row transitioned to `FAILED` is moved to `DEAD_LETTER` (+ `dead_letter_jobs` insert) in the same transaction; every row marks its old `job_executions` row as `ABANDONED` and records `LEASE_EXPIRED` in `scheduler_events`.

### 4.5 Optimistic vs. Pessimistic Locking Comparison

| Strategy | Where Used in Chronos | Mechanism | Best For | Weakness |
|---|---|---|---|---|
| **Pessimistic (`FOR UPDATE SKIP LOCKED`)** | Job claiming, lease reaping | Row-level DB lock inside transaction | High-contention queues where many workers compete for *any* available row | Holds DB connection for TX duration; keep TX ultra-short |
| **Optimistic (`version` column)** | Operator updates (cancel, manual retry, worker metadata updates) | `WHERE id = ? AND version = ?` (JPA `@Version` or explicit SQL) | Low-contention point edits where conflict is rare | Retry storms under extreme contention on the same row |
| **Fencing (`execution_generation`)** | Worker completion, retry, timeout, heartbeat | Monotonic counter incremented per claim | Preventing stale/paused workers from overwriting newer ownership | Requires external systems to honor the token for external side effects |

---

## 5. Transaction Boundaries & Isolation Assumptions

- **Default Isolation Level:** PostgreSQL `READ COMMITTED`.
  - Why not `SERIALIZABLE`? Under high worker contention on `jobs`, `SERIALIZABLE` produces frequent `40001 serialization_failure` aborts requiring full transaction retries. With `FOR UPDATE SKIP LOCKED`, atomic single-statement `UPDATE ... WHERE execution_generation = ?`, and `version` checks, `READ COMMITTED` delivers strict per-job correctness with drastically lower contention.
- **Short Transactions Only:** **Never** execute a `JobHandler` inside a database transaction. The pattern is strictly:
  1. TX 1: Claim (`< 5ms`)
  2. Outside TX: Execute handler (`ms` to `minutes`) + periodic short heartbeat TXs
  3. TX 2: Fenced completion/retry/DLQ (`< 5ms`)
- **Lock Ordering Discipline:** Multi-row updates (batch claim, batch reaper) always lock rows in deterministic order or via `SKIP LOCKED`, eliminating cross-transaction deadlocks.
- **Connection Pool Sizing:** Keep HikariCP pools bounded per JVM (`control-plane`: default 15, `worker`: default 8) so `N` horizontally scaled workers do not exhaust PostgreSQL `max_connections`.

---

## 6. Flyway Migration Plan

| Migration | Contents |
|---|---|
| `V1__initial_schema.sql` | All 7 tables with primary keys, foreign keys, `CHECK` and `UNIQUE` constraints |
| `V2__indexes.sql` | Partial and composite indexes optimized for claiming, reaping, and dashboard queries |
| `V3__maintenance_views.sql` | Optional read views (`v_job_overview`, `v_worker_health`) for monitoring queries |

---

## 7. Retention, Bloat & Scaling Notes

- **MVCC Bloat:** Frequently updated `jobs` rows generate dead tuples. Docker Compose / docs include recommended per-table autovacuum tuning:
  - `autovacuum_vacuum_scale_factor = 0.02`
  - `autovacuum_analyze_scale_factor = 0.01`
- **Heartbeat Pruning:** Scheduled maintenance task deletes `worker_heartbeats` older than 7 days (configurable) in bounded batches.
- **Future Scaling Path:** Range-partition `scheduler_events` and `worker_heartbeats` by `created_at`/`recorded_at` month once volume exceeds tens of millions of rows.
