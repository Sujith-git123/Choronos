# Chronos — Development Roadmap

> **Workflow Rule:** Phases execute sequentially. Each phase must compile cleanly, pass all tests, and document verification steps before advancing.  
> **Current Gate:** **Phase 0 complete** — awaiting approval to begin **Phase 1**.

---

## Phase Overview

| Phase | Title | Status |
|---|---|---|
| Phase 0 | Architecture & Planning | **Done (Awaiting Approval)** |
| Phase 1 | Core Job Engine | **Done** |
| Phase 2 | Java Concurrency Engine | **Done** |
| Phase 3 | Distributed Worker Architecture | **Done** |
| Phase 4 | Fault Tolerance (Retries, DLQ, Timeouts, Cancel) | **Done** |
| Phase 5 | Monitoring & Observability | **Done** |
| Phase 6 | Frontend Dashboard | **Done** |
| Phase 7 | Benchmarking & Optimization | **Done** |
| Phase 8 | Production-Quality Finalization | **Done** |

---

## Phase 0: Architecture & Planning *(Completed)*

**Deliverables:**
- [ARCHITECTURE.md](file:///C:/Users/sujit/OneDrive/Desktop/CHRONOS/docs/ARCHITECTURE.md)
- [DATABASE_DESIGN.md](file:///C:/Users/sujit/OneDrive/Desktop/CHRONOS/docs/DATABASE_DESIGN.md)
- [API_DESIGN.md](file:///C:/Users/sujit/OneDrive/Desktop/CHRONOS/docs/API_DESIGN.md)
- [CONCURRENCY_DESIGN.md](file:///C:/Users/sujit/OneDrive/Desktop/CHRONOS/docs/CONCURRENCY_DESIGN.md)
- [DEVELOPMENT_ROADMAP.md](file:///C:/Users/sujit/OneDrive/Desktop/CHRONOS/docs/DEVELOPMENT_ROADMAP.md)

**Verification:** Tooling inspected (`jdk-21.0.10`, Maven `3.9.6`, Node `22.14.0`, Docker `29.4.3`), all 8 required Mermaid diagrams created, requirement conflicts documented and resolved.

---

## Phase 1: Core Job Engine

**Goal:** Build the domain core, Flyway schema, persistence layer, basic scheduler, pluggable job handlers, and Job Management REST APIs.

**Modules / Files:**
- `backend/pom.xml` (parent POM with JDK 21 toolchain & dependency management)
- `chronos-domain`: `Job`, `JobStatus`, `JobPriority`, `JobStateMachine`, `RetryPolicy`, `AgingPolicy`, `JobHandler`, `JobContext`, `JobResult`, domain exceptions
- `chronos-persistence`: Flyway `V1__initial_schema.sql`, `V2__indexes.sql`, JPA entities, repositories, mappers
- `chronos-execution`: `JobHandlerRegistry`, 6 sample handlers (`EmailSimulationJob`, `ReportGenerationJob`, `DataProcessingJob`, `ImageProcessingJob`, `LongRunningJob`, `RandomFailureJob`)
- `chronos-control-plane` (minimal vertical slice): `JobManagementService`, `POST/GET/DELETE /api/v1/jobs`, global exception handler, OpenAPI config

**Key Risks:** Accidental domain→Spring coupling; invalid state transitions slipping past concurrent calls.  
**Acceptance Criteria:**
- Jobs can be submitted, persisted in PostgreSQL (and H2/Testcontainers for tests), retrieved with pagination, and executed by handlers.
- All illegal state transitions rejected cleanly (`409 Conflict`).
- Unit & persistence tests pass cleanly via Maven on JDK 21.

---

## Phase 2: Java Concurrency Engine

**Goal:** Implement the real Java concurrency subsystem and isolated concurrency lab.

**Modules / Files:**
- `chronos-concurrency`: `BoundedPriorityBlockingQueue`, `ChronosWorkerPool`, `ReleaseLeaseBackpressureHandler`, `ChronosMetrics` (`LongAdder`/`AtomicInteger`/`ConcurrentHashMap`), `JobClaimer` producer-consumer pipeline, aging comparator
- `chronos-concurrency-lab`: `DeadlockDemo` & `DeadlockFixed` (+ `ThreadMXBean` detector), `RaceConditionExperiment` (4 counter variants), `ConcurrentStructuresBenchmark`

**Key Risks:** Using unbounded queue accidentally; blocking claimer/heartbeat thread on rejection; flaky tests using `Thread.sleep`.  
**Acceptance Criteria:**
- Multiple jobs execute concurrently across a bounded pool.
- Queue saturation enforces capacity cap and triggers backpressure handler cleanly.
- Graceful shutdown completes in-flight jobs within grace period and releases queued jobs.
- Deadlock & race condition demonstrations pass deterministic latch/barrier tests without touching worker pools.

---

## Phase 3: Distributed Worker Architecture

**Goal:** Split execution into independent deployable worker JVMs with atomic claiming, leases, heartbeats, fencing tokens, and Redis wakeup notifications.

**Modules / Files:**
- `chronos-coordination`: `JdbcJobClaimRepository` (`FOR UPDATE SKIP LOCKED`), `LeaseRenewalService`, `LeaseReaperService`, `WorkerRegistryService`, `RedisWakeupPublisher`/`Subscriber` (with automatic degraded-poll fallback)
- `chronos-worker-app`: Standalone Spring Boot worker application with configurable `worker.id`, pool sizes, graceful shutdown lifecycle (`SmartLifecycle`)

**Key Risks:** Dual-worker claiming race; GC-paused zombie worker overwriting newer result; Redis outage halting workers.  
**Acceptance Criteria:**
- Multiple independent worker JVM processes safely compete for jobs.
- Competing workers never hold overlapping valid leases (verified by Testcontainers multi-thread/multi-connection test).
- Expired leases are automatically reclaimed and reassigned.
- Stale worker completion with outdated `execution_generation` is rejected (`0 rows`, `FENCED_OUT`).
- System continues claiming when Redis is stopped.

---

## Phase 4: Fault Tolerance

**Goal:** Complete retry engine, dead-letter queue, execution timeouts, cooperative cancellation, and failure simulation hooks.

**Modules / Files:**
- `chronos-execution`: retryable vs non-retryable exception classifier, exponential backoff + full jitter, timeout enforcer executor, cooperative cancellation propagation
- `chronos-control-plane`: DLQ endpoints (`/api/v1/dead-letter`, `/replay`), manual retry endpoint, cancellation endpoints, profile-gated Fault Injection Lab endpoints

**Key Risks:** Synchronized retry storms (no jitter); uninterruptible handlers masking timeouts; heartbeat pool starved by long jobs.  
**Acceptance Criteria:**
- Retryable failures reschedule with jittered exponential backoff (`1s, 2s, 4s, 8s...`).
- Non-retryable / exhausted jobs atomically enter `dead_letter_jobs` and can be replayed.
- Timeouts interrupt handlers and prevent late completion overwrites.
- Cancellation works immediately for `QUEUED`/`RETRY_WAIT` and cooperatively for `RUNNING`.

---

## Phase 5: Monitoring & Observability

**Goal:** Production-grade observability with Micrometer, Prometheus, Grafana, structured logging, and monitoring APIs.

**Modules / Files:**
- `chronos-monitoring`: custom gauges/counters/timers, MDC correlation (`jobId`, `workerId`, `executionGeneration`, `requestId`), metrics query facade backed by real DB queries
- `chronos-control-plane`: `/api/v1/metrics/*`, `/api/v1/workers/*`, `/api/v1/events/stream` (SSE)
- `infrastructure/prometheus/prometheus.yml`, `infrastructure/grafana/dashboards/chronos.json`

**Key Risks:** High-cardinality Prometheus labels (never put `jobId` in a metric tag!); blocking SSE emitters.  
**Acceptance Criteria:**
- Real worker, queue, latency percentile, retry, and fenced-out metrics scraped by Prometheus.
- Grafana dashboard renders live data from running control plane and workers.
- Structured logs enable tracing a job lifecycle end-to-end.

---

## Phase 6: Frontend Dashboard

**Goal:** Build a crisp, developer-infrastructure-grade React + TypeScript + Tailwind + Recharts dashboard consuming live backend APIs and SSE.

**Pages:**
1. **Dashboard** — KPI cards (total, running, completed, failed, active workers, queue depth, throughput, avg latency) + live status feed.
2. **Job Explorer** — Filterable/paginated table (status, priority, jobType), submit job modal, cancel/retry actions.
3. **Worker Monitoring** — Worker health, thread pool utilization, active threads, completed/failed counts, heartbeat age.
4. **Performance Analytics** — Real Recharts graphs (throughput over time, p50/p95/p99 latency, worker utilization, failure & retry rates).
5. **Fault Injection Lab** — Clearly labeled, isolated controls (worker crash simulation, job burst, random failures, high-priority flood, delay profile).
6. **Job Details** — Interactive execution timeline (`CREATED → QUEUED → RUNNING → ...`), retry attempts, fencing generation history, DLQ replay action.

**Acceptance Criteria:**
- Zero hardcoded/mock operational numbers.
- Live state transitions update automatically via SSE (with clean reconnect fallback).
- Production Vite build succeeds cleanly (`npm run build`).

---

## Phase 7: Benchmarking & Optimization

**Goal:** Produce reproducible, real performance measurements on available hardware and document evidence-based tuning.

**Deliverables (`benchmarks/`):**
- JMH microbenchmarks (counter contention, map contention, `BoundedPriorityBlockingQueue` vs `ArrayBlockingQueue`, aging comparator).
- Load generator testing `1,000`, `10,000`, and `100,000` jobs.
- Experiments comparing: 1/2/4/8/16 worker threads, queue capacities, priority distributions, optimistic vs pessimistic locking.
- Graphs & `benchmarks/PERFORMANCE_REPORT.md` documenting real measurements, bottlenecks, hardware specs, and optimizations made.

**Acceptance Criteria:** Every reported number comes verbatim from actual benchmark output files committed under `benchmarks/results/`.

---

## Phase 8: Production-Quality Finalization

**Goal:** Turn Chronos into a clean, one-command reproducible portfolio repository.

**Deliverables:**
- Multi-stage Dockerfiles (`infrastructure/docker/`)
- `docker-compose.yml` running PostgreSQL, Redis, Control Plane, 3 independent Worker nodes, Prometheus, Grafana, and Frontend Dashboard
- Spring profiles (`dev`, `prod`, `demo`) with environment-variable secrets (`.env.example`, zero committed secrets)
- GitHub Actions CI workflow (build, unit/integration/concurrency tests, frontend build)
- Polished root `README.md` with quickstart, architecture overview, interview talking points, and demo walkthrough
- Complete automated test suite verification

**Acceptance Criteria:** Clean clone boots via `docker compose up --build`, all health checks go green, all tests pass.

---

## Fault Tolerance Scenario Coverage Matrix (Section 8)

| # | Failure Scenario | Recovery Mechanism | Expected State Transition | Implementing Phase | Verification Test |
|---|---|---|---|---|---|
| 1 | Worker crashes mid-execution | Heartbeat stops → `LeaseReaper` reclaims expired lease | `RUNNING → QUEUED` (or `FAILED → DEAD_LETTER` if exhausted) | Phase 3 & 4 | Integration test expiring lease mid-job |
| 2 | Worker crashes before ack | Same as #1; idempotency handles duplicate work | `RUNNING → QUEUED → RUNNING → COMPLETED` | Phase 3 & 4 | Test simulated crash before commit |
| 3 | Database temporarily unavailable | HikariCP timeout + claimer exponential backoff + `503` readiness | Jobs remain durable; resume when DB returns | Phase 3 & 4 | Resilience test stopping/disconnecting DB |
| 4 | Redis unavailable | Best-effort pub/sub ignored; workers fall back to jittered polling | Normal `QUEUED → RUNNING → COMPLETED` | Phase 3 | Integration test with invalid/stopped Redis |
| 5 | Job exceeds timeout | Dedicated `timeoutExecutor` cancels `JobContext` + interrupts + fenced write | `RUNNING → RETRY_WAIT` / `FAILED → DEAD_LETTER` | Phase 4 | Unit + integration test with `LongRunningJob` |
| 6 | Multiple workers claim simultaneously | `FOR UPDATE SKIP LOCKED` + monotonic `execution_generation` | Disjoint `RUNNING` assignments, zero duplicates | Phase 3 | Deterministic `CountDownLatch` multi-worker test |
| 7 | Worker heartbeat stops | `workers.status → DEAD` + expired leases reclaimed | Worker `DEAD`, jobs reassigned | Phase 3 | Test freezing heartbeat sender |
| 8 | Job repeatedly fails | Exponential backoff + jitter up to `maxRetries` → DLQ | `RUNNING → RETRY_WAIT → ... → FAILED → DEAD_LETTER` | Phase 4 | Integration test with always-fail handler |
| 9 | Execution queue becomes full | `BoundedPriorityBlockingQueue` cap + `ReleaseLeaseBackpressureHandler` + claim pause | Unstarted jobs stay/return `QUEUED`; zero OOM | Phase 2 | Concurrency queue saturation test |
| 10 | Shutdown signal (`SIGTERM`) mid-job | `DRAINING` state, drain unstarted queue, `awaitTermination(grace)`, release remainder | In-flight `COMPLETED` or released `QUEUED`; worker `STOPPED` | Phase 2 & 3 | Graceful shutdown integration test |

---

## Next Step

Phase 0 documentation is complete. **Awaiting user approval** before initializing Maven modules and implementing **Phase 1: Core Job Engine**.
