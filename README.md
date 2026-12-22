# Chronos — Distributed Job Scheduling & Execution Engine

> A production-inspired distributed job scheduling platform built with **Java 21**, **Spring Boot 3.4**, **PostgreSQL 16**, **Redis 7**, **Prometheus/Grafana**, and **React + TypeScript**.  
> Engineered to demonstrate real Java concurrency, distributed coordination, fault tolerance, fencing tokens, and evidence-based performance analysis.

---

## Architecture Overview

Chronos cleanly separates the **Control Plane** (REST/SSE API, validation, idempotency, DLQ replay, lease reaping) from the **Execution Plane** (independently deployable worker JVMs with bounded priority pools).

```mermaid
flowchart LR
    UI["React Dashboard\n(SSE + Recharts)"] --> API["Control Plane\nSpring Boot :8080"]
    API -->|ACID TX| PG[("PostgreSQL 16\nDurable Source of Truth")]
    API -.->|Best-effort doorbell| Redis[("Redis 7\nPub/Sub Wakeup")]
    Redis -.-> W1 & W2 & W3
    W1["Worker 1 :8081"] & W2["Worker 2 :8082"] & W3["Worker 3 :8083"] -->|"FOR UPDATE SKIP LOCKED\n& Fenced Writes"| PG
    API & W1 & W2 & W3 --> Prom["Prometheus :9090"] --> Graf["Grafana :3000"]
```

### Core Guarantees & Explicit Non-Guarantees
- **Guarantees:** Durable PostgreSQL persistence, mutual exclusion of valid leases across competing workers, monotonic `execution_generation` fencing tokens rejecting stale writes, strict 9-state lifecycle transitions, bounded worker memory, automatic crash recovery within bounded lease windows.
- **Explicitly NOT Guaranteed:** Exactly-once execution of external side effects. Chronos is designed for **at-least-once execution with idempotency** (`idempotencyKey` on ingress + `fencedIdempotencyKey()` forwarded to downstream APIs). Losing Redis degrades notification latency only — never durability or correctness.

---

## Key Engineering Highlights

| Capability | Implementation |
|---|---|
| **Pure Domain Core** | `chronos-domain` — Zero Spring/JPA deps; 9-state `JobStateMachine`, `AgingPolicy`, `RetryPolicy` (exponential backoff + full jitter) |
| **Bounded Priority Queue** | `BoundedPriorityBlockingQueue` — Binary heap + `ReentrantLock` + `notEmpty`/`notFull` `Condition`s (solves unbounded `PriorityBlockingQueue` OOM risk) |
| **Custom Worker Pool** | `ChronosWorkerPool` — Named threads, per-`jobType` `Semaphore` bulkheads, `ReleaseLeaseBackpressureHandler`, graceful shutdown draining queued jobs |
| **Distributed Coordination** | `JdbcCoordinationRepository` — `FOR UPDATE OF j SKIP LOCKED` claiming, pairwise `unnest()` heartbeat renewal w/ piggybacked `CANCEL_REQUESTED`, lease reaper |
| **Fencing Tokens** | Monotonic `execution_generation` verified in every SQL write; stale workers are marked `FENCED_OUT` and skipped |
| **Isolated Executors** | Separate `claimer`, `heartbeat`, and `timeout` `ScheduledExecutorService` pools so slow jobs never starve heartbeats or timeouts |
| **Concurrency Lab** | `chronos-concurrency-lab` — Deterministic `CyclicBarrier` deadlock + `ThreadMXBean` dump + 2 fixes, 4-variant race condition lab, data structure comparisons |
| **Observability** | Micrometer + Prometheus low-cardinality metrics (`worker_id` only), Grafana dashboard, real DB monitoring APIs, bounded SSE stream |

---

## Measured Performance Highlights

All numbers below are verbatim from [benchmarks/PERFORMANCE_REPORT.md](benchmarks/PERFORMANCE_REPORT.md) (12-core Windows 11, JDK 21.0.10):

- **Thread Scaling (CPU-bound, 4k jobs):** `1w`: `5,279 j/s` → **`8w`: `23,170 j/s` (peak)** → `16w`: `18,834 j/s` (-18.7% oversubscription penalty)
- **Volume Scaling (8w, cap=1024):** `100,000` jobs at **`92,982 j/s`** with only **`6.37 MB`** heap growth (`17.76 → 24.13 MB`)
- **Queue Capacity vs Tail Latency:** `cap=32` `p99=0.753 ms` vs `cap=2048` `p99=7.968 ms` (**10.6× worse tail latency**, illustrating Little's Law)
- **JMH Steady-State (4 threads):** `LongAdder` **`210.99 ops/µs`** vs `AtomicInteger` `29.14 ops/µs` (**7.2×**); `ConcurrentHashMap` **`21.00 ops/µs`** vs `synchronizedMap` `3.72 ops/µs` (**5.6×**); `BoundedPriorityBlockingQueue` **`7.31 ops/µs`** vs `ArrayBlockingQueue` `8.40 ops/µs` (~13% overhead)

*(Scope note: Benchmarks above measure the in-memory engine & primitives; use `scripts/load-generator.ps1` against Docker Compose for end-to-end HTTP+PostgreSQL throughput.)*

---

## Quickstart (Docker Compose)

1. Copy environment template and set local passwords:
   ```powershell
   Copy-Item .env.example .env
   ```
2. Start the entire distributed stack (PostgreSQL, Redis, Control Plane, 3 Worker JVMs, Prometheus, Grafana, React Dashboard):
   ```powershell
   docker compose up --build
   ```
3. Open services:
   - **Chronos Dashboard:** `http://localhost:5173`
   - **Control Plane Swagger UI:** `http://localhost:8080/swagger-ui.html`
   - **Prometheus:** `http://localhost:9090`
   - **Grafana:** `http://localhost:3000` (credentials from `.env`)

### Demo Walkthrough
1. Open **Job Explorer** → submit jobs across all 6 types (`EMAIL_SIMULATION`, `REPORT_GENERATION`, `DATA_PROCESSING`, `IMAGE_PROCESSING`, `LONG_RUNNING`, `RANDOM_FAILURE`).
2. Open **Workers** to watch all 3 independent worker JVMs compete safely via `SKIP LOCKED`.
3. Open **Fault Lab** *(enabled in local Compose via `CHRONOS_FAULT_INJECTION_ENABLED=true`, returns `404` when off)*:
   - Trigger a **job burst** and inspect live SSE KPI updates & Analytics percentiles.
   - Trigger **random failures** and inspect retry backoff + DLQ replay on **Job Details**.
   - **Simulate worker crash** and watch `LeaseReaper` mark the worker `DEAD` and recover active leases.

---

## Local Build & Tests (Without Docker)

> **JDK 21 Note:** If your ambient `PATH` defaults to JDK 17, point `JAVA_HOME` to JDK 21 before running Maven.

```powershell
$env:JAVA_HOME = 'C:\Program Files\Java\jdk-21.0.10'
$env:Path = "$env:JAVA_HOME\bin;$env:Path"

# Full backend build & test suite (Testcontainers PG ITs skip cleanly if Docker is stopped)
mvn -f backend\pom.xml test -B

# Run isolated concurrency demonstrations (deadlock, race conditions, structures)
java -cp "backend\chronos-concurrency-lab\target\classes;backend\chronos-concurrency\target\classes;backend\chronos-domain\target\classes" io.chronos.lab.ConcurrencyLabMain

# Frontend production build
Push-Location frontend; npm ci; npm run build; Pop-Location
```

---

## Repository Structure

```
CHRONOS/
├── backend/
│   ├── chronos-domain/          # Pure Java 21 domain model, state machine, policies, SPIs
│   ├── chronos-concurrency/     # BoundedPriorityBlockingQueue, ChronosWorkerPool, LongAdder metrics
│   ├── chronos-persistence/     # Flyway PostgreSQL 16 migrations, JPA entities, repositories
│   ├── chronos-coordination/    # SKIP LOCKED SQL claiming, unnest renewal, fencing, reaper, Redis wakeup
│   ├── chronos-execution/       # JobHandlerRegistry (RWLock), JobExecutionEngine, 6 sample handlers
│   ├── chronos-control-plane/   # REST API, DLQ, Workers, Metrics, SSE, profile-gated Fault Lab
│   ├── chronos-worker-app/      # Standalone worker JVM host with isolated executors & Micrometer export
│   ├── chronos-concurrency-lab/ # Isolated deadlock + race condition + structure comparison demos
│   └── chronos-benchmarks/      # JMH microbenchmarks & thread-pool scaling harness
├── frontend/                    # React + TypeScript + Tailwind + Recharts + Axios dashboard
├── infrastructure/              # Multi-stage Dockerfiles, Nginx, Prometheus, Grafana dashboards
├── benchmarks/                  # Raw CSV measurements & PERFORMANCE_REPORT.md
├── docs/                        # Architecture, DB, API, Concurrency, and Roadmap docs
├── scripts/                     # load-generator.ps1
├── .github/workflows/ci.yml     # GitHub Actions CI pipeline
├── .env.example
└── docker-compose.yml
```

---

## Documentation Index

- [ARCHITECTURE.md](docs/ARCHITECTURE.md) — High-level architecture, module graph, state machine, ADRs, 8 Mermaid diagrams
- [DATABASE_DESIGN.md](docs/DATABASE_DESIGN.md) — PostgreSQL 16 schema, ER diagram, atomic SQL, indexes, isolation analysis
- [API_DESIGN.md](docs/API_DESIGN.md) — REST & SSE contracts, validation, idempotency, status codes
- [CONCURRENCY_DESIGN.md](docs/CONCURRENCY_DESIGN.md) — Thread pool diagram, bounded priority queue, locking matrix, aging formula
- [DEVELOPMENT_ROADMAP.md](docs/DEVELOPMENT_ROADMAP.md) — Phase 0–8 completion status & fault scenario matrix
- [PERFORMANCE_REPORT.md](benchmarks/PERFORMANCE_REPORT.md) — Real JMH & scaling benchmark results
