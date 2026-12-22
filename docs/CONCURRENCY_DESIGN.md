# Chronos — Concurrency & Synchronization Design

> **Target Runtime:** Java 21 (`C:\Program Files\Java\jdk-21.0.10`)  
> **Core Principle:** Strictly bounded resources, isolated executors, explicit lock ordering, deterministic concurrency tests (barriers/latches, never `Thread.sleep` for synchronization).

---

## 1. Worker Thread Pool & Bounded Producer-Consumer Architecture

```mermaid
flowchart TB
    subgraph Triggers["Wakeup Sources (Producer Drivers)"]
        RedisSub["Redis Pub/Sub Listener\n(best-effort doorbell)"]
        PollSched["Claim Poll Scheduler\n(jittered ScheduledExecutor)"]
    end

    subgraph ClaimPlane["Producer Stage (Single/Small Claimer)"]
        Claimer["JobClaimer\n(requests min(batch, remainingCapacity))"]
        PG[("PostgreSQL\nFOR UPDATE SKIP LOCKED")]
    end

    subgraph QueueStage["Bounded Buffer (Memory Safe)"]
        Queue["BoundedPriorityBlockingQueue\nReentrantLock + notEmpty/notFull\nPriority + Anti-Starvation Aging"]
    end

    subgraph ExecutionStage["Consumer Stage (ChronosWorkerPool)"]
        T1["chronos-worker-1"]
        T2["chronos-worker-2"]
        T3["chronos-worker-3"]
        TN["chronos-worker-N\n(core..max)"]
        Bulkhead["Per-JobType Semaphores\n(optional bulkhead)"]
        Map["ConcurrentHashMap\nActiveExecutions"]
    end

    subgraph IsolatedControl["Isolated Control Executors (Never Starved)"]
        HB["Heartbeat & Lease Renewer\nScheduledExecutorService (1 thread)"]
        TO["Timeout Enforcer\nScheduledExecutorService (1 thread)"]
        CW["Completion Writer\nFenced DB TX"]
    end

    RedisSub --> Claimer
    PollSched --> Claimer
    Claimer -->|"Claim batch <= capacity"| PG
    PG -->|"Claimed jobs (gen++)"| Claimer
    Claimer -->|"offer() (non-blocking w/ check)"| Queue
    Queue -->|"take()"| T1 & T2 & T3 & TN
    T1 & T2 & T3 & TN --> Bulkhead
    T1 & T2 & T3 & TN --> Map
    T1 & T2 & T3 & TN --> CW
    CW -->|"WHERE execution_generation = gen"| PG
    HB -->|"Reads ActiveExecutions\nRenews leases + receives cancels"| PG
    TO -->|"Interrupts overdue Futures"| Map
```

**Why separate executors matter:** If a burst of slow/blocked job handlers saturates every worker thread in `ChronosWorkerPool`, the **heartbeat executor** and **timeout enforcer** continue running undisturbed on dedicated single-threaded scheduled pools — preventing false lease expirations and hung timeouts.

---

## 2. Solving the Unbounded `PriorityBlockingQueue` Conflict

`java.util.concurrent.PriorityBlockingQueue` is **unbounded** — its `put()` never blocks and its capacity grows until `OutOfMemoryError`.

To satisfy **both** priority scheduling **and** strict bounded memory, `chronos-concurrency` implements:

### `BoundedPriorityBlockingQueue<E>` (implements `BlockingQueue<E>`)

- **Data structure:** Binary min-heap (`Object[]` or `PriorityQueue<E>`) with fixed `capacity`.
- **Synchronization:** Single `ReentrantLock` with two `Condition` objects:
  - `notEmpty` — signaled when an element is added so waiting consumer threads wake up.
  - `notFull` — signaled when an element is removed so waiting producers wake up.
- **Operations:**
  - `offer(E)` — returns `false` immediately when `size == capacity` (no heap expansion).
  - `offer(E, timeout, unit)` — waits on `notFull.awaitNanos(nanos)` for bounded backpressure.
  - `put(E)` — blocks cleanly until capacity opens.
  - `take()` — blocks cleanly until an element is available, always returning the highest effective-priority item.
  - `remainingCapacity()` — lock-guarded exact value (used by `JobClaimer` before querying PostgreSQL!).
- **Trade-off note:** A single lock serializes enqueue/dequeue in $O(\log n)$ time (~tens of nanoseconds for capacity ≤ 1024), which is orders of magnitude smaller than PostgreSQL claim latency (~1–5ms) and job execution time.

---

## 3. Custom `ChronosWorkerPool` Configuration & Backpressure

| Parameter | Default | Purpose |
|---|---|---|
| `corePoolSize` | `4` (or `Runtime.availableProcessors()`) | Baseline worker threads |
| `maxPoolSize` | `8` | Burst ceiling (bounded — never `Integer.MAX_VALUE`) |
| `keepAliveTime` | `60s` | Reclaims idle burst threads |
| `queueCapacity` | `64` | Strict ceiling on locally buffered claimed jobs |
| `threadFactory` | Named `chronos-worker-<workerId>-<n>` | Readable thread dumps & profiling |
| `rejectedExecutionHandler` | `ReleaseLeaseBackpressureHandler` | Custom policy (see below) |
| `shutdownGracePeriod` | `30s` | Time allowed for in-flight jobs to complete on `SIGTERM` |

### Why Standard Rejection Policies Fail Here
- `AbortPolicy`: Throws exception; unless handled carefully, claimed job stays stuck in `RUNNING` until lease expiry.
- `DiscardPolicy` / `DiscardOldestPolicy`: **Silently drops** durable jobs — unacceptable.
- `CallerRunsPolicy`: Runs an arbitrary slow job on the `JobClaimer` thread, halting claims and risking thread starvation.

### `ReleaseLeaseBackpressureHandler` (Chronos Policy)
1. Increments `chronos.worker.rejected_tasks` counter (`AtomicLong`).
2. Signals `JobClaimer` to pause claiming (exponential backoff, e.g., `250ms → 2s`).
3. Schedules an immediate compensating release (`status = QUEUED`, `worker_id = NULL`, `lease_expires_at = NULL`, `execution_generation` untouched or incremented cleanly) so another worker with spare capacity can pick up the job without waiting for lease expiry.

### Graceful Shutdown Protocol (`SIGTERM` / `SmartLifecycle`)
1. Transition worker state `ACTIVE → DRAINING` in PostgreSQL.
2. Stop `JobClaimer` and Redis subscription (no new claims).
3. Drain unstarted jobs remaining in `BoundedPriorityBlockingQueue` and release them back to `QUEUED` immediately.
4. Call `executor.shutdown()` and `awaitTermination(shutdownGracePeriod)`.
5. If tasks remain after grace period: signal cooperative cancellation on all `ActiveExecution` contexts, call `executor.shutdownNow()`, wait briefly (`5s`) for cleanup, then release any still-incomplete leases for immediate reassignment (or allow normal expiry).
6. Stop heartbeat and timeout executors cleanly.
7. Transition worker state `DRAINING → STOPPED` in PostgreSQL.

---

## 4. Priority Scheduling & Anti-Starvation Aging

Both the PostgreSQL claim query and the in-memory `BoundedPriorityBlockingQueue` comparator compute the same deterministic effective score:

$$\text{effectiveScore}(j, t) = W(\text{priority}_j) + \min\!\left(B_{\max},\; \left\lfloor \frac{\max(0, t - t_{\text{avail}, j})}{\Delta_{\text{age}}} \right\rfloor \cdot B_{\text{step}}\right)$$

Default constants:
- Base weights: `HIGH = 100`, `MEDIUM = 50`, `LOW = 10`
- Aging interval $\Delta_{\text{age}} = 15\text{s}$
- Aging boost $B_{\text{step}} = 15$
- Max boost $B_{\max} = 200$ (prevents numeric overflow and guarantees bounded starvation window)

**Worked Anti-Starvation Example:**
- A `HIGH` job arriving fresh has score `100`.
- A `LOW` job starts at score `10`.
- After waiting `90s` (`6` intervals): `10 + 6 * 15 = 100` (ties fresh `HIGH`; tie-break `available_at ASC` favors the older `LOW` job!).
- After waiting `105s` (`7` intervals): `10 + 7 * 15 = 115 > 100` (strictly outranks newly arriving `HIGH` jobs).

---

## 5. Thread-Safe Metrics & Atomic Primitives

| Metric | Primitive | Why |
|---|---|---|
| Total submitted jobs | `LongAdder` | Better write scalability than `AtomicLong` under multi-threaded ingress bursts (striped cells) |
| Total completed jobs | `LongAdder` | Updated by every worker thread on completion |
| Total failed jobs | `LongAdder` | Updated on failures |
| Retried jobs | `LongAdder` | Updated on retry transitions |
| Fenced-out writes | `AtomicLong` | Rare event; exact single atomic read |
| Currently executing jobs | `AtomicInteger` | Exact gauge incremented/decremented in `try`/`finally` |
| Per-job-type counters | `ConcurrentHashMap<String, LongAdder>` | Lock-free reads via `computeIfAbsent` |
| Execution latency histogram | Micrometer `Timer` (with percentiles `0.5`, `0.95`, `0.99`) | Exact Prometheus histogram export |

---

## 6. Concurrency Primitives & Locking Matrix

| Primitive | Component | Purpose |
|---|---|---|
| `ReentrantLock` + `Condition` | `BoundedPriorityBlockingQueue` | Explicit producer/consumer blocking with separate wait sets |
| `ReentrantReadWriteLock` | `JobHandlerRegistry` / runtime config cache | Concurrent lock-free-like reads during high dispatch rate; rare atomic swaps on reload |
| `Semaphore` | Per-`jobType` bulkhead limiter | Caps concurrent heavy jobs (e.g., max 2 concurrent `ImageProcessingJob`s per worker) |
| `AtomicInteger` / `AtomicLong` / `LongAdder` | Metrics, claimer pause flags, generation guards | Lock-free progress guarantees |
| `AtomicBoolean` | `JobContext.cancelled` | Cooperative cancellation flag with happens-before visibility across threads |
| `CompletableFuture` | Timeout wrapper & async SSE fan-out | Composable non-blocking completion & cancellation hooks |
| `ConcurrentHashMap` | `activeExecutions` map | Safe concurrent access by worker threads, heartbeat thread, timeout thread |
| `ScheduledExecutorService` | Heartbeat, timeout, lease reaper, poll timer | Isolated deterministic periodic scheduling |
| Pessimistic DB Lock (`SKIP LOCKED`) | `JobClaimer`, `LeaseReaper` | Disjoint multi-worker claiming |
| Optimistic DB Lock (`@Version`) | Control plane point updates | Conflict detection on rare concurrent edits |

---

## 7. Timeout & Cooperative Cancellation Mechanics

1. Each job execution registers an `ActiveExecution(jobId, executionGeneration, JobContext, Thread, ScheduledFuture<?> timeoutTask)` in `ConcurrentHashMap`.
2. **Timeout path:** Dedicated `timeoutExecutor` schedules a one-shot task at `executionTimeoutMs`. If still active when fired:
   - Calls `context.requestCancel(CancelReason.TIMEOUT)`.
   - Calls `workerThread.interrupt()`.
   - Immediately transitions execution state via fenced SQL (`TIMED_OUT` → retry or DLQ).
   - If the uncooperative handler eventually returns later, its fencing check fails (`execution_generation` or `status` no longer `RUNNING`) and its return value is discarded.
3. **Cooperative cancel path:** Operator calls `POST /api/v1/jobs/{jobId}/cancel` → DB status `CANCEL_REQUESTED` → next heartbeat receives `status = CANCEL_REQUESTED` → calls `context.requestCancel(CancelReason.OPERATOR)` and interrupts the thread.
4. Handlers (`LongRunningJob`, `DataProcessingJob`, etc.) periodically check `context.throwIfCancelled()` and respect `InterruptedException`.

---

## 8. Isolated Concurrency Lab (`chronos-concurrency-lab`)

Completely decoupled from `chronos-worker-app` so experiments **can never** deadlock or starve production pools.

### 8.1 Deadlock Demonstration & Fix
- **Deadlock version:** Thread A acquires `lockA` → `lockB`; Thread B acquires `lockB` → `lockA`. Uses a `CyclicBarrier(2)` (not `Thread.sleep`!) to deterministically trigger the deadlock.
- **Coffman Conditions Documented:**
  1. *Mutual Exclusion* — Intrinsic/explicit locks held exclusively.
  2. *Hold and Wait* — Each thread holds its first lock while waiting for the second.
  3. *No Preemption* — Locks cannot be forcibly revoked.
  4. *Circular Wait* — `T1 → lockB → T2 → lockA → T1`.
- **Detection:** Automated test/CLI inspects `ManagementFactory.getThreadMXBean().findDeadlockedThreads()` and prints thread dump stack traces (matching `jstack <pid>` diagnosis).
- **Fixed version:** Global consistent lock ordering (`System.identityHashCode` / explicit integer rank) breaks *Circular Wait*. Secondary variant uses `tryLock(timeout)` + backoff to break *Hold and Wait*.
- **Safety:** Lab spawns isolated daemon threads with bounded runtime guards for tests.

### 8.2 Race Condition Experiment (4 Implementations)
Increment shared counter across `T` threads × `N` iterations using a `CountDownLatch` start gate:
1. `UnsafeCounter` (`count++` — lost updates demonstrating non-atomic read-modify-write).
2. `SynchronizedCounter` (`synchronized void increment()`).
3. `AtomicCounter` (`AtomicInteger.incrementAndGet()`).
4. `LockedCounter` (`ReentrantLock`).

Reports actual vs expected count, error delta, and wall-clock throughput (generated live, never hardcoded).

### 8.3 Concurrent Data Structures Comparison
Benchmarks & documents trade-offs between:
- `Collections.synchronizedMap(new HashMap<>())` vs `ConcurrentHashMap`
- `ArrayBlockingQueue` vs `BoundedPriorityBlockingQueue`
- `AtomicInteger` vs `LongAdder` (under contention)

### 8.4 Thread Pool Sizing Experiments
Parameterized harness runs `1, 2, 4, 8, 16` worker threads across:
- **CPU-bound workload** (illustrating plateau near core count + context-switch overhead)
- **I/O-bound workload** (illustrating Little's Law / Goetz sizing formula $N_{\text{threads}} = N_{\text{cpu}} \cdot U_{\text{cpu}} \cdot (1 + W/C)$)

All numbers are produced strictly from real runs in Phase 7.

---

## 9. Deterministic Concurrency Testing Standards

1. **No `Thread.sleep` for coordination:** Use `CountDownLatch`, `CyclicBarrier`, `Phaser`, and `CompletableFuture.get(timeout)`.
2. **Injectable `Clock`:** Aging formulas, exponential backoff, lease expiration, and scheduling checks take a `java.time.Clock` so unit tests advance time instantaneously.
3. **Bounded test timeouts:** Every concurrency test uses JUnit `@Timeout` and `await(5, SECONDS)` so a bug fails fast instead of hanging CI.
4. **Virtual / Platform thread note:** Core worker pools use **platform threads** explicitly to demonstrate OS thread pool sizing, bounded queues, CPU contention, and thread dump diagnostics as required.
