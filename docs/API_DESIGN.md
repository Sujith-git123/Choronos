# Chronos — REST & SSE API Design

> **Base Path:** `/api/v1`  
> **Documentation:** OpenAPI 3.1 / Swagger UI at `/swagger-ui.html` (SpringDoc)  
> **Serialization:** JSON (`camelCase`), UTC ISO-8601 timestamps (`2026-12-22T10:30:00Z`), UUID identifiers.

---

## 1. Conventions & Envelope Format

### Success Envelope

```json
{
  "data": { ... },
  "meta": {
    "requestId": "req-9f8e7d6c",
    "timestamp": "2026-12-22T10:30:00Z"
  }
}
```

### Paginated Envelope

```json
{
  "data": [ ... ],
  "page": {
    "number": 0,
    "size": 20,
    "totalElements": 1420,
    "totalPages": 71
  },
  "meta": {
    "requestId": "req-1a2b3c4d",
    "timestamp": "2026-12-22T10:30:00Z"
  }
}
```

### Error Format (Consistent Problem Payload)

```json
{
  "error": {
    "code": "INVALID_STATE_TRANSITION",
    "message": "Cannot cancel job in terminal status COMPLETED",
    "details": {
      "jobId": "01941234-abcd-7000-8000-000000000001",
      "currentStatus": "COMPLETED",
      "requestedAction": "CANCEL"
    },
    "fieldErrors": []
  },
  "meta": {
    "requestId": "req-deadbeef",
    "timestamp": "2026-12-22T10:30:00Z"
  }
}
```

### HTTP Status Code Matrix

| Code | Usage |
|---|---|
| `200 OK` | Reads, idempotent duplicate submission (same payload hash), immediate cancel, retry/replay accepted |
| `201 Created` | New job created (`Location: /api/v1/jobs/{jobId}`) |
| `202 Accepted` | Cancellation requested on a `RUNNING` job (`CANCEL_REQUESTED`), async burst submitted |
| `400 Bad Request` | Bean Validation failure, malformed JSON, invalid pagination/sort parameters |
| `404 Not Found` | Unknown `jobId` or `workerId` |
| `409 Conflict` | Invalid state transition, idempotency key reused with different payload, cyclic dependency |
| `422 Unprocessable Entity` | Unknown `jobType`, payload violates handler schema |
| `429 Too Many Requests` | Ingress rate limit / backpressure guard triggered (`Retry-After` header included) |
| `503 Service Unavailable` | PostgreSQL temporarily unavailable |

---

## 2. Job Management APIs

### 2.1 `POST /api/v1/jobs` — Submit a Job

Optional header `Idempotency-Key` (if omitted, `idempotencyKey` body field is used; if both omitted, server generates a UUIDv4 so every job still carries a unique key). If both are provided, header takes precedence.

**Request:**
```json
{
  "jobType": "REPORT_GENERATION",
  "payload": {
    "reportName": "quarterly-revenue",
    "format": "PDF",
    "simulateDelayMs": 1500
  },
  "priority": "HIGH",
  "scheduledAt": "2026-12-22T10:35:00Z",
  "maxRetries": 3,
  "executionTimeoutMs": 30000,
  "idempotencyKey": "report-2026-q4-001",
  "dependsOnJobIds": []
}
```

**Validation Rules:**
- `jobType`: non-blank, must match a registered handler type.
- `payload`: valid JSON object, max `64 KB` (configurable).
- `priority`: `HIGH` | `MEDIUM` | `LOW` (default `MEDIUM`).
- `scheduledAt`: optional UTC instant; defaults to `now()`.
- `maxRetries`: `0..10` (default `3`).
- `executionTimeoutMs`: `100..3600000` (default `30000`).
- `dependsOnJobIds`: max 20 UUIDs; each must exist; cycle check enforced.

**Response (`201 Created`):**
```json
{
  "data": {
    "jobId": "01941234-abcd-7000-8000-000000000001",
    "jobType": "REPORT_GENERATION",
    "priority": "HIGH",
    "status": "QUEUED",
    "payload": { "reportName": "quarterly-revenue", "format": "PDF", "simulateDelayMs": 1500 },
    "createdAt": "2026-12-22T10:30:00Z",
    "scheduledAt": "2026-12-22T10:35:00Z",
    "availableAt": "2026-12-22T10:35:00Z",
    "startedAt": null,
    "completedAt": null,
    "retryCount": 0,
    "maxRetries": 3,
    "workerId": null,
    "executionGeneration": 0,
    "executionTimeoutMs": 30000,
    "idempotencyKey": "report-2026-q4-001",
    "lastErrorCode": null,
    "lastErrorMessage": null
  },
  "meta": { "requestId": "req-001", "timestamp": "2026-12-22T10:30:00Z" }
}
```

### 2.2 `GET /api/v1/jobs` — List Jobs (Filtered & Paginated)

Query params:
- `status` (repeatable or comma-separated)
- `priority` (`HIGH`, `MEDIUM`, `LOW`)
- `jobType`
- `workerId`
- `from` / `to` (ISO-8601 `createdAt` bounds)
- `page` (default `0`), `size` (default `20`, max `100`)
- `sort` (`createdAt,desc` | `scheduledAt,asc` | `priority,desc`) — allowlisted fields only.

### 2.3 `GET /api/v1/jobs/{jobId}` — Job Details

Returns full `JobResponse` plus execution summary (latest attempt, duration, worker info, dependency statuses).

### 2.4 `GET /api/v1/jobs/{jobId}/timeline` — Execution Timeline

Returns chronological `scheduler_events` + `job_executions` entries so the UI can render `CREATED → QUEUED → RUNNING → RETRY_WAIT → RUNNING → COMPLETED` with failure details and fencing generations.

### 2.5 `GET /api/v1/jobs/{jobId}/executions` — Attempt History

Returns paginated `JobExecutionResponse[]` including `attemptNumber`, `executionGeneration`, `workerId`, `status`, `durationMs`, `fencedOut`, `errorClass`, `errorMessage`.

### 2.6 `POST /api/v1/jobs/{jobId}/cancel` — Cancel Job

- From `CREATED`, `QUEUED`, `RETRY_WAIT` → transitions immediately to `CANCELLED` (`200 OK`).
- From `RUNNING` → transitions to `CANCEL_REQUESTED` (`202 Accepted`); cooperative cancellation delivered via next heartbeat response (and optionally Redis cancel notification).
- From `COMPLETED`, `CANCELLED` → `409 Conflict`.

### 2.7 `DELETE /api/v1/jobs/{jobId}` — Cancel / Archive Alias

Preserves immutable execution history by delegating to the cancellation state machine:
- `CREATED` / `QUEUED` / `RETRY_WAIT` → transitions to `CANCELLED` (`200 OK`).
- `RUNNING` → transitions to `CANCEL_REQUESTED` (`202 Accepted`).
- `COMPLETED` / `CANCELLED` / `DEAD_LETTER` → `409 Conflict` (history preserved).

### 2.8 `POST /api/v1/jobs/{jobId}/retry` — Manual Retry

Allowed from `FAILED` and `DEAD_LETTER` (delegating to DLQ replay semantics when dead-lettered). Resets `retryCount` to `0`, clears error fields, sets `availableAt = now()`, transitions to `QUEUED`, logs `MANUAL_RETRY_REQUESTED`. Returns `200 OK`.

---

## 3. Dead-Letter Queue (DLQ) APIs

| Method & Path | Description |
|---|---|
| `GET /api/v1/dead-letter` | Paginated list of dead-lettered jobs (filter by `reasonCode`, `jobType`, `replayed`) |
| `GET /api/v1/dead-letter/{jobId}` | Detailed DLQ record including `payloadSnapshot` and `finalExecution` |
| `POST /api/v1/dead-letter/{jobId}/replay` | Re-queues job (`DEAD_LETTER → QUEUED`), resets `retryCount = 0`, increments `replayCount`, sets `replayedAt` & `replayedBy` |

---

## 4. Worker APIs

### 4.1 `GET /api/v1/workers`

Optional query param: `status`. Returns all workers with:
```json
{
  "workerId": "worker-node-1-a8f3",
  "hostname": "chronos-worker-1",
  "pid": 4218,
  "status": "ACTIVE",
  "poolCoreSize": 4,
  "poolMaxSize": 8,
  "queueCapacity": 64,
  "activeThreads": 3,
  "queuedTasks": 12,
  "availableCapacity": 52,
  "utilizationPct": 37.5,
  "completedTasks": 14820,
  "failedTasks": 41,
  "lastHeartbeatAt": "2026-12-22T10:29:58Z",
  "registeredAt": "2026-12-22T09:00:00Z"
}
```

### 4.2 `GET /api/v1/workers/{workerId}`

Returns detailed worker state + currently leased jobs.

### 4.3 `GET /api/v1/workers/{workerId}/heartbeats`

Query params: `windowMinutes` (default `30`, max `1440`). Returns sampled heartbeat series for utilization charts.

---

## 5. Monitoring & Analytics APIs

All values are computed strictly from real PostgreSQL records and live Micrometer meters — never hardcoded or fabricated.

| Method & Path | Query Params | Response Highlights |
|---|---|---|
| `GET /api/v1/metrics/overview` | — | `totalJobs`, `queuedJobs`, `runningJobs`, `completedJobs`, `failedJobs`, `deadLetterJobs`, `retryWaitJobs`, `activeWorkers`, `queueDepth`, `currentThroughputPerSec`, `avgLatencyMs` |
| `GET /api/v1/metrics/throughput` | `windowMinutes` (default `60`), `bucketSeconds` (default `60`) | Time-series buckets of `submitted`, `completed`, `failed`, `retried` counts |
| `GET /api/v1/metrics/latency` | `windowMinutes` (default `60`), `jobType` (optional) | Real PostgreSQL `percentile_cont` calculations for `avg`, `p50`, `p95`, `p99`, `max` execution duration and queue wait time |
| `GET /api/v1/metrics/failures` | `windowMinutes` (default `60`) | Breakdown by `errorClass`, `jobType`, retry rate, DLQ rate, `fencedOutCount`, `leaseExpiredCount` |

---

## 6. Live Updates via SSE

### `GET /api/v1/events/stream`

- Content-Type: `text/event-stream`
- Supports browser auto-reconnect and `Last-Event-ID`.
- Backpressure: bounded per-subscriber emission buffer; slow consumers are dropped cleanly so they never block the control plane.

Event types:
- `job.status_changed` — `{ jobId, jobType, fromStatus, toStatus, workerId, executionGeneration, timestamp }`
- `worker.heartbeat` — `{ workerId, status, activeThreads, queuedTasks, availableCapacity, lastHeartbeatAt }`
- `metrics.snapshot` — emitted every `2s` (real `overview` counters)
- `heartbeat` — keep-alive comment every `15s`

---

## 7. Fault Injection Lab APIs (Profile-Gated)

Enabled **only** when `chronos.fault-injection.enabled=true` (returns `404` when disabled in `prod`). Every job created by the lab is tagged in payload metadata with `"_labSimulation": true`.

| Method & Path | Description |
|---|---|
| `POST /api/v1/lab/workers/{workerId}/simulate-crash` | Instructs the target worker (via control signal table/Redis) to stop heartbeats and abort/simulate crash so `LeaseReaper` recovery can be observed live |
| `POST /api/v1/lab/jobs/burst` | Submits a bounded batch (`1..500`) of simulated jobs with configurable mix of types & priorities |
| `POST /api/v1/lab/jobs/random-failures` | Submits `RandomFailureJob` batch with configurable `failureProbability` (`0.0..1.0`) and `retryable` ratio |
| `POST /api/v1/lab/jobs/high-priority-flood` | Submits a burst of `HIGH` priority jobs alongside `LOW` jobs to demonstrate aging anti-starvation |
| `POST /api/v1/lab/delay-profile` | Sets an artificial execution delay profile (bounded `0..30000ms`) for subsequent lab jobs |

---

## 8. Concurrency & DTO Rules

- **No Entity Leakage:** JPA entities never appear in controller signatures or responses.
- **MapStruct / Explicit Mappers:** Clean mapping layer in `chronos-control-plane` (`JobDtoMapper`, `WorkerDtoMapper`).
- **Actuator Exposure:** `/actuator/health` (with DB & Redis details, readiness/liveness probes), `/actuator/metrics`, `/actuator/prometheus`.
