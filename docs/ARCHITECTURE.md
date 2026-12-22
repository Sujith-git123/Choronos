# Chronos — System Architecture

> **Status:** Phase 0 (Architecture & Planning) — Awaiting approval before Phase 1 implementation.  
> **Delivery Guarantee:** At-least-once job execution with idempotency support and monotonic fencing tokens. Chronos explicitly does **not** claim exactly-once execution for external side effects.

---

## 1. Executive Summary

**Chronos** is a distributed job scheduling and execution platform designed around strict separation between the **control plane** (API, validation, scheduling metadata, observability, operator actions) and the **execution plane** (independently deployable worker JVM processes with bounded thread pools).

Core architectural tenets:

1. **PostgreSQL is the single durable source of truth** for job state, leases, fencing tokens, execution history, dead-letter storage, and audit events.
2. **Redis is strictly auxiliary** — used for low-latency wakeup notifications (pub/sub "doorbell"), lightweight dashboard/metrics caching, and optional distributed rate limiting. Losing Redis degrades latency, never durability or correctness.
3. **At-least-once execution with fencing** — crashes or GC pauses recover automatically via leases and monotonically increasing `execution_generation` fencing tokens, preventing stale workers from overwriting newer state.
4. **Bounded concurrency everywhere** — every worker pool, queue, HTTP ingress, and claim batch is strictly bounded to prevent memory exhaustion and unbounded tail latency.
5. **Domain isolation** — business rules (state machine, aging formula, retry policy) live in a pure Java module with zero Spring, JPA, or Redis dependencies.

---

## 2. Environment Baseline (Inspected)

During Phase 0 repository inspection of `C:\Users\sujit\OneDrive\Desktop\CHRONOS`:

| Tool | Detected State | Architectural Implication |
|---|---|---|
| Repository contents | Empty directory | Greenfield multi-module Maven + Vite/React setup |
| Default `java` on `PATH` | Temurin JDK **17.0.20.1** | Must **not** rely on ambient `java` for compilation |
| Installed JDK 21 | `C:\Program Files\Java\jdk-21.0.10` | Configure `JAVA_HOME` / Maven Toolchains (`toolchains.xml`) to target JDK 21; Docker uses `eclipse-temurin:21` |
| Maven | `3.9.6` | Ready for multi-module reactor build |
| Node.js | `v22.14.0` | Ready for React + TypeScript + Vite frontend |
| Docker | `29.4.3` | Ready for Testcontainers and Docker Compose |
| Git | Installed | Ready for versioned commits per phase |

---

## 3. High-Level System Architecture

```mermaid
flowchart TB
    Client["Client / Dashboard (React + TS)"]
    Prom["Prometheus"]
    Graf["Grafana"]

    subgraph ControlPlane["Control Plane (Spring Boot API)"]
        API["REST API & SSE Gateway"]
        JobSvc["Job Management & State Machine"]
        Sched["Priority / Aging Scheduler"]
        Reaper["Lease Expiration Reaper"]
        Monitor["Metrics & Fault Injection Lab"]
    end

    subgraph Storage["Infrastructure"]
        PG[("PostgreSQL 16\nDurable Source of Truth")]
        Redis[("Redis 7\nWakeup Pub/Sub & Cache")]
    end

    subgraph ExecutionPlane["Execution Plane (Independent Worker JVMs)"]
        W1["Worker 1\nBounded Pool + Heartbeat"]
        W2["Worker 2\nBounded Pool + Heartbeat"]
        W3["Worker 3\nBounded Pool + Heartbeat"]
    end

    Client -->|"HTTP /api/v1/* & SSE"| API
    API --> JobSvc
    API --> Monitor
    JobSvc -->|"ACID TX"| PG
    JobSvc -.->|"Best-effort publish"| Redis
    Sched --> PG
    Reaper -->|"FOR UPDATE SKIP LOCKED"| PG

    Redis -.->|"Doorbell wakeup"| W1
    Redis -.->|"Doorbell wakeup"| W2
    Redis -.->|"Doorbell wakeup"| W3

    W1 -->|"Atomic Claim / Heartbeat / Fenced Write"| PG
    W2 -->|"Atomic Claim / Heartbeat / Fenced Write"| PG
    W3 -->|"Atomic Claim / Heartbeat / Fenced Write"| PG

    ControlPlane -.->|"/actuator/prometheus"| Prom
    W1 -.->|"/actuator/prometheus"| Prom
    W2 -.->|"/actuator/prometheus"| Prom
    W3 -.->|"/actuator/prometheus"| Prom
    Prom --> Graf
```

### Control Plane vs. Execution Plane

| Concern | Control Plane (`chronos-control-plane`) | Execution Plane (`chronos-worker-app`) |
|---|---|---|
| Deployment | 1..N stateless API instances | 1..N independent worker JVM instances |
| Primary responsibilities | Job CRUD, validation, idempotency check, cancellation requests, DLQ replay, lease reaping, SSE streaming, metrics API | Worker registration, periodic heartbeats, capacity-aware job claiming, bounded pool execution, retry backoff computation, cooperative cancellation |
| Executes job handlers? | **No** (strict isolation) | **Yes** |
| Failure impact | No running jobs lost; workers continue executing and persisting results | Heartbeat stops → lease expires → Control Plane reaper (or surviving peer) recovers jobs |

---

## 4. Module Boundaries & Dependency Graph

Chronos uses a **multi-module Maven backend** so that architectural boundaries and zero circular dependencies are enforced at compile time by Maven.

```
chronos/
├── backend/
│   ├── pom.xml                        # Parent POM (Java 21, Spring Boot 3.x, dependency management)
│   ├── chronos-domain/                # Pure Java: Job, JobStatus, StateMachine, Priority, RetryPolicy, AgingPolicy, JobHandler SPI
│   ├── chronos-concurrency/           # BoundedPriorityBlockingQueue, ChronosWorkerPool, backpressure, atomic metrics, Lock experiments
│   ├── chronos-persistence/           # Flyway migrations, JPA entities, JDBC atomic claim/fence repositories, mappers
│   ├── chronos-coordination/          # Distributed claiming, leases, heartbeats, fencing enforcement, Redis wakeup adapter
│   ├── chronos-execution/             # Built-in JobHandlers, JobExecutionEngine, timeout/cancellation runner, retry executor
│   ├── chronos-monitoring/            # Micrometer meters, Actuator config, structured logging helpers, metrics query facade
│   ├── chronos-control-plane/         # Spring Boot app: REST API, SSE, OpenAPI, global exception handler, LeaseReaper, Fault Lab
│   ├── chronos-worker-app/            # Spring Boot app: independent worker JVM host, lifecycle manager, graceful shutdown
│   └── chronos-concurrency-lab/       # Isolated deadlock demo, race condition suite, data structure comparison harness
├── frontend/                          # React + TypeScript + Tailwind + Recharts + Axios
├── benchmarks/                        # JMH microbenchmarks + load generator + report artifacts
├── infrastructure/
│   ├── docker/                        # Multi-stage Dockerfiles (control-plane, worker, frontend)
│   ├── prometheus/                    # prometheus.yml + alert rules
│   └── grafana/                       # Provisioned datasources + Chronos dashboards
├── docs/                              # Architecture, DB, API, Concurrency, Roadmap, Runbooks
├── scripts/                           # Helper scripts for local demo, fault injection, benchmarks
├── docker-compose.yml
└── README.md
```

### Mapping to Logical Capabilities

| Prompt Module | Physical Location |
|---|---|
| `domain` | `chronos-domain` |
| `scheduler` | `chronos-domain` (aging/priority policy) + `chronos-coordination` (dispatch/claim) |
| `retry` | `chronos-domain` (backoff/jitter policy) + `chronos-execution` (exception classification & DLQ routing) |
| `concurrency` | `chronos-concurrency` + `chronos-concurrency-lab` |
| `persistence` | `chronos-persistence` |
| `coordination` | `chronos-coordination` |
| `execution` | `chronos-execution` |
| `workers` | `chronos-worker-app` |
| `monitoring` | `chronos-monitoring` |
| `api` / `configuration` | `chronos-control-plane` & `chronos-worker-app` |

### Compile-Time Dependency Graph (Acyclic)

```mermaid
flowchart LR
    Domain["chronos-domain\n(zero framework deps)"]
    Conc["chronos-concurrency"]
    Pers["chronos-persistence"]
    Coord["chronos-coordination"]
    Exec["chronos-execution"]
    Mon["chronos-monitoring"]
    CP["chronos-control-plane\n(deployable)"]
    Worker["chronos-worker-app\n(deployable)"]
    Lab["chronos-concurrency-lab"]

    Conc --> Domain
    Pers --> Domain
    Coord --> Domain
    Coord --> Pers
    Exec --> Domain
    Exec --> Conc
    Mon --> Domain
    Mon --> Conc
    CP --> Coord
    CP --> Mon
    Worker --> Coord
    Worker --> Exec
    Worker --> Mon
    Lab --> Conc
```

**Invariants:**
- `chronos-domain` never imports Spring, Hibernate, Jackson, or Redis.
- `chronos-control-plane` never depends on `chronos-execution` (cannot accidentally run job payloads inside the API JVM).
- Zero cycles exist in the Maven reactor DAG.

---

## 5. Job Lifecycle & State Machine

All state mutations are validated by `JobStateMachine` in `chronos-domain` **and** guarded in SQL `WHERE status = ...` clauses so concurrent writers cannot violate lifecycle invariants.

### Valid States (9)

- `CREATED` — Initial persisted state before enqueue validation completes (recorded in `scheduler_events`).
- `QUEUED` — Eligible for claiming once `available_at <= now()` and all dependencies are `COMPLETED`.
- `RUNNING` — Actively leased by a worker under a specific `execution_generation`.
- `RETRY_WAIT` — Failed transiently; waiting until `available_at` (exponential backoff + jitter) before becoming claimable again.
- `CANCEL_REQUESTED` — Operator requested cancellation while `RUNNING`; awaiting cooperative termination.
- `CANCELLED` — Terminal. Cancelled before execution or cooperatively stopped while running.
- `COMPLETED` — Terminal. Succeeded and persisted under the valid fencing token.
- `FAILED` — Execution failed non-retryably or exhausted retries; transitions to `DEAD_LETTER` when DLQ routing applies (also kept as an explicit inspectable state if DLQ auto-routing is disabled).
- `DEAD_LETTER` — Terminal-until-replayed. Archived in `dead_letter_jobs` for operator inspection and manual replay.

```mermaid
stateDiagram-v2
    [*] --> CREATED
    CREATED --> QUEUED: enqueue
    CREATED --> CANCELLED: cancel

    QUEUED --> RUNNING: worker claims (gen++)
    QUEUED --> CANCELLED: cancel

    RUNNING --> COMPLETED: success (valid gen)
    RUNNING --> RETRY_WAIT: retryable failure & retries < max
    RUNNING --> FAILED: non-retryable or retries >= max
    RUNNING --> CANCEL_REQUESTED: operator cancel request
    RUNNING --> QUEUED: lease expired & retries remain (gen++)

    CANCEL_REQUESTED --> CANCELLED: cooperative stop confirmed
    CANCEL_REQUESTED --> COMPLETED: finished before observing cancel (valid gen)
    CANCEL_REQUESTED --> FAILED: failed while cancelling (valid gen)
    CANCEL_REQUESTED --> QUEUED: lease expired before ack (re-reconcile)

    RETRY_WAIT --> QUEUED: backoff elapsed (scheduler promotion)
    RETRY_WAIT --> RUNNING: direct claim when available_at <= now()
    RETRY_WAIT --> CANCELLED: cancel

    FAILED --> DEAD_LETTER: move to DLQ
    FAILED --> QUEUED: manual retry (operator)

    DEAD_LETTER --> QUEUED: manual replay (operator, resets retry count)

    COMPLETED --> [*]
    CANCELLED --> [*]
```

### Transition Enforcement Rules

- Any transition not listed above throws `InvalidJobStateTransitionException` (mapped to HTTP `409 Conflict`).
- Every state change appends an immutable row to `scheduler_events` inside the **same** PostgreSQL transaction.
- `COMPLETED` and `CANCELLED` are strictly terminal — attempting to cancel, retry, or overwrite them fails cleanly.
- Workers cannot transition a job unless `(id, worker_id, execution_generation)` matches the current row in PostgreSQL.

---

## 6. Core Runtime Sequences

### 6.1 Job Submission Sequence

```mermaid
sequenceDiagram
    autonumber
    participant C as Client
    participant API as Control Plane API
    participant Svc as JobManagementService
    participant PG as PostgreSQL
    participant R as Redis Pub/Sub

    C->>API: POST /api/v1/jobs (payload, priority, idempotencyKey)
    API->>API: Validate DTO & timeout/retry bounds
    API->>Svc: submitJob(command)
    Svc->>PG: BEGIN TX
    Svc->>PG: Check existing job by idempotency_key
    alt Duplicate key, identical request hash
        PG-->>Svc: Existing job
        Svc-->>API: Return existing job (200 OK)
    else Duplicate key, conflicting payload
        PG-->>Svc: Existing job (different hash)
        Svc-->>API: Throw IdempotencyConflictException (409)
    else New job
        Svc->>PG: INSERT jobs (CREATED -> QUEUED, available_at=scheduledAt)
        Svc->>PG: INSERT job_dependencies (if any)
        Svc->>PG: INSERT scheduler_events (JOB_SUBMITTED, JOB_QUEUED)
        Svc->>PG: COMMIT TX
        Svc--)R: PUBLISH chronos:jobs:available (best-effort)
        Note over Svc,R: Redis failure is logged & ignored;<br/>workers still discover jobs via polling.
        Svc-->>API: JobResponse (201 Created)
    end
    API-->>C: HTTP Response
```

### 6.2 Distributed Job Claiming Sequence

```mermaid
sequenceDiagram
    autonumber
    participant W1 as Worker 1
    participant W2 as Worker 2
    participant PG as PostgreSQL
    participant Pool as W1 Bounded Pool

    par Competing claim requests
        W1->>PG: BEGIN TX — Claim up to availableCapacity jobs
        W2->>PG: BEGIN TX — Claim up to availableCapacity jobs
    end

    Note over PG: SELECT id FROM jobs<br/>WHERE status IN ('QUEUED','RETRY_WAIT')<br/>AND available_at <= now()<br/>ORDER BY effective_score DESC, available_at ASC<br/>FOR UPDATE SKIP LOCKED LIMIT :n

    PG-->>W1: Locks & returns Job A (gen=0 -> gen=1, lease=+30s)
    PG-->>W2: Skips locked Job A; locks & returns Job B (gen=0 -> gen=1)

    W1->>PG: INSERT job_executions (Job A, W1, gen=1) + scheduler_events
    W1->>PG: COMMIT TX

    W2->>PG: INSERT job_executions (Job B, W2, gen=1) + scheduler_events
    W2->>PG: COMMIT TX

    W1->>Pool: enqueue(Job A, gen=1)
    Note over W1,Pool: No two workers ever hold<br/>the same valid lease.
```

### 6.3 Worker Execution Lifecycle

```mermaid
stateDiagram-v2
    [*] --> STARTING: JVM boot & register
    STARTING --> ACTIVE: heartbeat loop started
    ACTIVE --> ACTIVE: claim -> queue -> execute -> heartbeat -> fenced write
    ACTIVE --> DRAINING: SIGTERM / graceful shutdown
    DRAINING --> STOPPED: in-flight done or grace elapsed; unstarted released
    ACTIVE --> DEAD: missed heartbeats > threshold (detected by LeaseReaper)
    DEAD --> [*]
    STOPPED --> [*]
```

Per-job execution stages inside an `ACTIVE` worker:

1. `CLAIMED` — Ownership persisted in PostgreSQL with `(worker_id, execution_generation, lease_expires_at)`.
2. `QUEUED_LOCAL` — Placed in worker's bounded priority queue (never exceeds `availableCapacity`).
3. `RUNNING` — Acquired by a pool thread; registered in `ConcurrentHashMap<UUID, ActiveExecution>`; cooperative `JobContext` created.
4. `HEARTBEATING` — Independent `ScheduledExecutorService` periodically renews lease for all active executions while `JobHandler.execute(ctx)` runs.
5. `COMPLETING` — Fenced SQL update verifies `execution_generation` still matches; updates `jobs`, `job_executions`, `scheduler_events` atomically.
6. `FENCED_OUT` — If update affects `0` rows, worker logs warning, increments `chronos.jobs.fenced_out`, and discards result without corrupting current state.

### 6.4 Retry & Dead-Letter Mechanism

```mermaid
flowchart TD
    Fail["JobExecution throws exception or times out"]
    Classify{"Retryable exception?\n(and not non-retryable)"}
    CheckAttempts{"retryCount < maxRetries?"}
    Calc["Compute delay:\nmin(maxDelay, base * 2^attempt)\nwith full jitter: random(0, delay)"]
    RetryWait["TX: status = RETRY_WAIT\nretry_count++, available_at = now() + delay\nworker_id = NULL, lease = NULL"]
    Failed["TX: status = FAILED\nrecord final error details"]
    DLQ["Same TX: status = DEAD_LETTER\nINSERT dead_letter_jobs\nINSERT scheduler_events"]
    Replay["Operator POST /dead-letter/{jobId}/replay\nReset retry_count=0, status=QUEUED"]

    Fail --> Classify
    Classify -- "Yes" --> CheckAttempts
    Classify -- "No (poison payload / validation)" --> Failed
    CheckAttempts -- "Yes" --> Calc --> RetryWait
    CheckAttempts -- "No (exhausted)" --> Failed
    Failed --> DLQ
    DLQ -.-> Replay
```

Default backoff profile (configurable per job or globally):
- Attempt 1 failure → initial delay `1s` (jittered in `[0, 1s]`)
- Attempt 2 failure → `2s` (jittered in `[0, 2s]`)
- Attempt 3 failure → `4s` (jittered in `[0, 4s]`)
- Attempt 4 failure → `8s` (jittered in `[0, 8s]`)
- Cap (`maxDelay`): `60s` (configurable)

### 6.5 Worker Crash Recovery & Fencing Token Protection

```mermaid
sequenceDiagram
    autonumber
    participant W1 as Worker 1 (slow/paused)
    participant PG as PostgreSQL
    participant Reaper as LeaseReaper (Control Plane)
    participant W2 as Worker 2

    W1->>PG: Claim Job A (gen=1, lease=T0+30s)
    Note over W1: Stop-the-world GC pause or network partition<br/>Heartbeats stop after T0+10s
    Reaper->>PG: Scan expired leases (now > T0+30s)
    PG-->>Reaper: Job A (worker=W1, gen=1, expired)
    Reaper->>PG: TX: Mark W1 execution ABANDONED,<br/>status=QUEUED, worker_id=NULL, lease=NULL<br/>(or FAILED->DEAD_LETTER if max retries exceeded)
    Reaper->>PG: Mark W1 status=DEAD if worker heartbeat stale

    W2->>PG: Claim Job A
    PG-->>W2: Granted Job A (gen=2, lease=T1+30s)

    Note over W1: Worker 1 resumes thinking it still owns Job A!
    W1->>PG: UPDATE jobs SET status='COMPLETED'<br/>WHERE id=JobA AND execution_generation=1 AND worker_id=W1
    PG-->>W1: 0 rows updated! (current gen=2)
    W1->>W1: Log FENCED_OUT, increment metric, abort write

    W2->>PG: UPDATE jobs SET status='COMPLETED'<br/>WHERE id=JobA AND execution_generation=2 AND worker_id=W2
    PG-->>W2: 1 row updated — success!
```

---

## 7. Architectural Rationale & Trade-Offs

### 7.1 Why PostgreSQL is the Durable Source of Truth
- **ACID durability:** Job creation, state transition, execution log, and audit event commit atomically in one transaction.
- **No split-brain storage:** Keeping jobs in both Redis and Postgres would introduce dual-write hazards requiring complex reconciliation.
- **SQL expressiveness:** Complex claiming predicates (priority + aging + `available_at` + dependency readiness + partial indexes) run directly inside PostgreSQL.
- **Redis role:** Strictly a low-latency wakeup channel (`PUBLISH`/`SUBSCRIBE` to avoid polling delays) and optional read cache for aggregated dashboard snapshots.

### 7.2 Why Bounded Queues Are Mandatory
- An unbounded queue turns transient slowdowns into catastrophic `OutOfMemoryError` crashes and silent multi-minute latency buildup (violating Little's Law: $L = \lambda W$).
- A bounded queue enforces an explicit memory ceiling, keeps waiting time predictable, and converts overload into observable backpressure signals.

### 7.3 Why Database Row Locking (`FOR UPDATE SKIP LOCKED`) Is Used
- Eliminates lock contention between competing workers: each worker skips rows locked by another transaction instead of blocking.
- Requires zero external lock manager (no ZooKeeper, no Redlock pitfalls under clock skew or GC pauses).
- Guarantees mutual exclusion inside the database's own ACID transaction boundary.
- Trade-off: Throughput saturates before pure in-memory queues (typically several thousand claims/sec on modest PG hardware), which we intentionally mitigate via **batch claiming** (`LIMIT availableCapacity`) and measure empirically in Phase 7.

### 7.4 Why Leases Are Required
- In distributed systems, a worker process can vanish via `SIGKILL`, OOM, host crash, or network partition without releasing its locks.
- Time-bounded leases (`lease_expires_at`), extended only while the worker actively sends heartbeats, guarantee that stranded jobs are automatically reclaimed within a bounded recovery window (`leaseDuration + reaperInterval`).

### 7.5 Why Fencing Tokens (`execution_generation`) Are Useful
- Leases alone cannot stop a *delayed* worker that paused past lease expiration from waking up and sending a stale completion write.
- A monotonically increasing integer (`execution_generation`) increments on every claim. Every worker write includes `WHERE execution_generation = :token`. Stale tokens are mathematically guaranteed to be rejected inside PostgreSQL.
- **External side-effect caveat:** If a handler calls an external payment API that ignores fencing tokens, Chronos cannot unilaterally prevent a duplicate outbound call — handlers must forward `idempotencyKey` (or `jobId:executionGeneration`) to downstream APIs.

### 7.6 Why Idempotency Is Necessary
- **Ingress idempotency:** Clients retrying timed-out `POST /api/v1/jobs` requests must not create duplicate jobs. Enforced via `UNIQUE(idempotency_key)` + payload SHA-256 fingerprint.
- **Execution idempotency:** Because crashes between side effect execution and DB acknowledgement cause retries (at-least-once), job handlers must treat `(jobId, businessKey)` as an idempotency token and be safe to re-run.

### 7.7 Why Worker Pools Should Be Independently Configurable
- CPU-bound jobs (`DataProcessingJob`, `ImageProcessingJob`) scale near `#cores` threads; extra threads only add context-switching overhead.
- I/O-bound jobs (`EmailSimulationJob`, `ReportGenerationJob`) benefit from larger pools proportional to wait/service ratio.
- Separate configurable pools allow deploying specialized worker nodes (e.g., `cpu-pool` vs `io-pool`) and isolating slow/noisy jobs via bulkheads.

### 7.8 How the System Handles Backpressure (Multi-Layer)
1. **Worker Claim Gate:** Workers only execute `CLAIM` when `localQueue.remainingCapacity() > 0` and only request `min(maxBatchSize, remainingCapacity)`.
2. **Bounded Local Queue:** Hard cap on buffered jobs in worker memory (see `CONCURRENCY_DESIGN.md`).
3. **Custom Rejection Handler:** If a race ever causes pool submission rejection, the worker pauses claiming and immediately releases the unstarted lease back to `QUEUED` (never silently dropping tasks and never running blocking payloads on the heartbeat thread).
4. **API Ingress Protection:** Configurable max batch size, payload size limit, and optional Redis/in-memory rate limit returning `429 Too Many Requests` with `Retry-After`.
5. **Degraded DB Protection:** Connection pool exhaustion or PG outage triggers exponential backoff in claimers and returns `503 Service Unavailable` with readiness probe `DOWN`.

### 7.9 Guarantees vs. Non-Guarantees

| Chronos **Guarantees** | Chronos **Does NOT Guarantee** |
|---|---|
| Durable persistence of accepted jobs (survives API/worker/Redis restarts) | Exactly-once execution of external side effects |
| Mutual exclusion of valid leases across workers | Hard real-time firing at exact millisecond of `scheduledAt` |
| Monotonic `execution_generation` rejecting stale worker DB writes | Prevention of duplicate calls to external systems ignoring fencing/idempotency keys |
| Strict legal state transitions per job | Strict global FIFO ordering across distributed workers under contention |
| Bounded worker memory for queued tasks | Unlimited throughput without scaling PostgreSQL IOPS / partitioning |
| Eventual recovery of crashed workers' jobs within bounded lease window | Zero latency impact when PostgreSQL is unavailable |

---

## 8. Resolved Requirement Conflicts & Trade-Offs

| # | Conflict / Tension | Resolution |
|---|---|---|
| 1 | Prompt asks for `PriorityBlockingQueue` AND strictly forbids unbounded worker queues (`PriorityBlockingQueue` is unbounded in JDK). | Implement `BoundedPriorityBlockingQueue<T>` backed by a binary heap + `ReentrantLock` + `notEmpty`/`notFull` `Condition`s (or `Semaphore`-gated priority queue) with a strict `capacity` ceiling. |
| 2 | Prompt specifies Java 21, but default `PATH` JDK is 17 (`jdk-21.0.10` is also installed). | Explicitly configure JDK 21 via `JAVA_HOME`/Maven Toolchains in scripts and docs, and `eclipse-temurin:21` in Dockerfiles. |
| 3 | Both `FAILED` and `DEAD_LETTER` states exist, with retry APIs on both jobs and DLQ. | Non-retryable or exhausted failures transition `RUNNING → FAILED → DEAD_LETTER` atomically (both events audited). Manual replay works from `FAILED` (if non-DLQ) and from `DEAD_LETTER` (resetting retry count). |
| 4 | `DELETE /api/v1/jobs/{jobId}` vs immutable execution history/auditability. | `DELETE` cancels non-terminal jobs (`CREATED`/`QUEUED`/`RETRY_WAIT`) or requests cancellation (`RUNNING` → `202`), rather than physically deleting audit rows. |
| 5 | Fault Injection Lab endpoints vs production safety. | Gated behind `chronos.fault-injection.enabled=true` (enabled in `dev`/`demo` Compose profile, off by default in `prod`). |
| 6 | Redis coordination vs PostgreSQL durability. | Redis pub/sub is strictly a best-effort wakeup hint; workers always fall back to jittered DB polling when Redis is down. |
| 7 | `job_dependencies` table requested in DB schema while core MVP focuses on single jobs. | Schema models DAG edges cleanly with self-loop constraint (`CHECK (job_id <> depends_on_job_id)`); claim query enforces `NOT EXISTS` unmet dependencies with an index so it is fast and zero-cost when unused. |

---

## 9. Related Documentation

- [DATABASE_DESIGN.md](file:///C:/Users/sujit/OneDrive/Desktop/CHRONOS/docs/DATABASE_DESIGN.md) — Schema, ER diagram, critical SQL, indexes, isolation analysis.
- [API_DESIGN.md](file:///C:/Users/sujit/OneDrive/Desktop/CHRONOS/docs/API_DESIGN.md) — REST & SSE contracts, validation, error codes, idempotency.
- [CONCURRENCY_DESIGN.md](file:///C:/Users/sujit/OneDrive/Desktop/CHRONOS/docs/CONCURRENCY_DESIGN.md) — Worker pool, thread pool diagram, locking matrix, aging formula, concurrency lab.
- [DEVELOPMENT_ROADMAP.md](file:///C:/Users/sujit/OneDrive/Desktop/CHRONOS/docs/DEVELOPMENT_ROADMAP.md) — Phase 0–8 execution plan, fault scenario matrix, acceptance criteria.
