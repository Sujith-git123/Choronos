export type JobStatus =
  | 'CREATED'
  | 'QUEUED'
  | 'RUNNING'
  | 'COMPLETED'
  | 'FAILED'
  | 'RETRY_WAIT'
  | 'CANCEL_REQUESTED'
  | 'CANCELLED'
  | 'DEAD_LETTER';

export type JobPriority = 'HIGH' | 'MEDIUM' | 'LOW';

export const JOB_TYPES = [
  'EMAIL_SIMULATION',
  'REPORT_GENERATION',
  'DATA_PROCESSING',
  'IMAGE_PROCESSING',
  'LONG_RUNNING',
  'RANDOM_FAILURE',
] as const;

export interface ResponseMeta {
  requestId: string;
  timestamp: string;
}

export interface ApiResponse<T> {
  data: T;
  meta: ResponseMeta;
}

export interface PagedResponse<T> {
  data: T[];
  page: {
    number: number;
    size: number;
    totalElements: number;
    totalPages: number;
  };
  meta: ResponseMeta;
}

export interface JobResponse {
  jobId: string;
  jobType: string;
  priority: JobPriority;
  status: JobStatus;
  payload: Record<string, unknown>;
  createdAt: string;
  scheduledAt: string;
  availableAt: string;
  startedAt: string | null;
  completedAt: string | null;
  retryCount: number;
  maxRetries: number;
  workerId: string | null;
  executionGeneration: number;
  executionTimeoutMs: number;
  idempotencyKey: string;
  lastErrorCode: string | null;
  lastErrorMessage: string | null;
}

export interface JobExecutionResponse {
  id: string;
  jobId: string;
  workerId: string;
  executionGeneration: number;
  attemptNumber: number;
  status: string;
  startedAt: string;
  finishedAt: string | null;
  durationMs: number | null;
  result: Record<string, unknown> | null;
  errorClass: string | null;
  errorMessage: string | null;
  retryable: boolean | null;
  fencedOut: boolean;
}

export interface TimelineEventItem {
  id: number;
  eventType: string;
  fromStatus: JobStatus | null;
  toStatus: JobStatus | null;
  workerId: string | null;
  executionGeneration: number | null;
  message: string;
  createdAt: string;
}

export interface JobTimelineResponse {
  jobId: string;
  currentStatus: JobStatus;
  events: TimelineEventItem[];
}

export interface DeadLetterJobResponse {
  id: string;
  jobId: string;
  reasonCode: string;
  failureReason: string;
  lastErrorClass: string | null;
  retryCount: number;
  movedAt: string;
  replayedAt: string | null;
  replayCount: number;
  replayedBy: string | null;
}

export interface WorkerResponse {
  workerId: string;
  hostname: string;
  pid: number;
  status: 'STARTING' | 'ACTIVE' | 'DRAINING' | 'STOPPED' | 'DEAD' | string;
  poolCoreSize: number;
  poolMaxSize: number;
  queueCapacity: number;
  activeThreads: number;
  queuedTasks: number;
  availableCapacity: number;
  utilizationPct: number;
  completedTasks: number;
  failedTasks: number;
  lastHeartbeatAt: string;
  registeredAt: string;
}

export interface OverviewMetrics {
  totalJobs: number;
  queuedJobs: number;
  runningJobs: number;
  completedJobs: number;
  failedJobs: number;
  retryWaitJobs: number;
  deadLetterJobs: number;
  cancelledJobs: number;
  activeWorkers: number;
  totalWorkers: number;
  queueDepth: number;
  currentThroughputPerSec: number;
  avgLatencyMs: number;
}

export interface ThroughputBucket {
  bucketStart: string;
  submitted: number;
  completed: number;
  failed: number;
  retried: number;
}

export interface LatencyMetrics {
  windowMinutes: number;
  sampleCount: number;
  avgMs: number;
  p50Ms: number;
  p95Ms: number;
  p99Ms: number;
  maxMs: number;
}

export interface FailureMetrics {
  windowMinutes: number;
  totalExecutions: number;
  failedExecutions: number;
  timedOutExecutions: number;
  fencedOutExecutions: number;
  leaseExpiredEvents: number;
  dlqTotal: number;
  failureRatePct: number;
  retryRatePct: number;
  failuresByErrorClass: Record<string, number>;
}

export interface SubmitJobPayload {
  jobType: string;
  payload: Record<string, unknown>;
  priority: JobPriority;
  maxRetries: number;
  executionTimeoutMs: number;
  idempotencyKey?: string;
}

export interface LabActionSummary {
  action: string;
  jobsSubmitted: number;
  sampleJobIds: string[];
  details: Record<string, unknown>;
}
