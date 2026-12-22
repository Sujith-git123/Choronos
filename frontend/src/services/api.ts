import axios from 'axios';
import type {
  ApiResponse,
  DeadLetterJobResponse,
  FailureMetrics,
  JobExecutionResponse,
  JobPriority,
  JobResponse,
  JobStatus,
  JobTimelineResponse,
  LabActionSummary,
  LatencyMetrics,
  OverviewMetrics,
  PagedResponse,
  SubmitJobPayload,
  ThroughputBucket,
  WorkerResponse,
} from '../types/chronos';

const baseURL = import.meta.env.VITE_API_BASE_URL || '/api/v1';

export const http = axios.create({
  baseURL,
  timeout: 15_000,
  headers: { 'Content-Type': 'application/json' },
});

export const chronosApi = {
  // Jobs
  async listJobs(params: {
    status?: JobStatus | '';
    priority?: JobPriority | '';
    jobType?: string;
    page?: number;
    size?: number;
    sort?: string;
  }): Promise<PagedResponse<JobResponse>> {
    const query: Record<string, string | number> = {
      page: params.page ?? 0,
      size: params.size ?? 20,
      sort: params.sort ?? 'createdAt,desc',
    };
    if (params.status) query.status = params.status;
    if (params.priority) query.priority = params.priority;
    if (params.jobType) query.jobType = params.jobType;
    const { data } = await http.get<PagedResponse<JobResponse>>('/jobs', { params: query });
    return data;
  },

  async getJob(jobId: string): Promise<JobResponse> {
    const { data } = await http.get<ApiResponse<JobResponse>>(`/jobs/${jobId}`);
    return data.data;
  },

  async getTimeline(jobId: string): Promise<JobTimelineResponse> {
    const { data } = await http.get<ApiResponse<JobTimelineResponse>>(`/jobs/${jobId}/timeline`);
    return data.data;
  },

  async getExecutions(jobId: string): Promise<PagedResponse<JobExecutionResponse>> {
    const { data } = await http.get<PagedResponse<JobExecutionResponse>>(`/jobs/${jobId}/executions`, {
      params: { size: 50 },
    });
    return data;
  },

  async submitJob(payload: SubmitJobPayload): Promise<JobResponse> {
    const { data } = await http.post<ApiResponse<JobResponse>>('/jobs', payload);
    return data.data;
  },

  async cancelJob(jobId: string): Promise<JobResponse> {
    const { data } = await http.post<ApiResponse<JobResponse>>(`/jobs/${jobId}/cancel`);
    return data.data;
  },

  async retryJob(jobId: string): Promise<JobResponse> {
    const { data } = await http.post<ApiResponse<JobResponse>>(`/jobs/${jobId}/retry`);
    return data.data;
  },

  // Dead-Letter Queue
  async listDeadLetter(page = 0, size = 20): Promise<PagedResponse<DeadLetterJobResponse>> {
    const { data } = await http.get<PagedResponse<DeadLetterJobResponse>>('/dead-letter', {
      params: { page, size },
    });
    return data;
  },

  async replayDeadLetter(jobId: string): Promise<JobResponse> {
    const { data } = await http.post<ApiResponse<JobResponse>>(`/dead-letter/${jobId}/replay`);
    return data.data;
  },

  // Workers
  async listWorkers(): Promise<WorkerResponse[]> {
    const { data } = await http.get<ApiResponse<WorkerResponse[]>>('/workers');
    return data.data;
  },

  // Metrics
  async getOverview(): Promise<OverviewMetrics> {
    const { data } = await http.get<ApiResponse<OverviewMetrics>>('/metrics/overview');
    return data.data;
  },

  async getThroughput(windowMinutes = 30, bucketSeconds = 60): Promise<ThroughputBucket[]> {
    const { data } = await http.get<ApiResponse<ThroughputBucket[]>>('/metrics/throughput', {
      params: { windowMinutes, bucketSeconds },
    });
    return data.data;
  },

  async getLatency(windowMinutes = 60, jobType?: string): Promise<LatencyMetrics> {
    const { data } = await http.get<ApiResponse<LatencyMetrics>>('/metrics/latency', {
      params: { windowMinutes, ...(jobType ? { jobType } : {}) },
    });
    return data.data;
  },

  async getFailures(windowMinutes = 60): Promise<FailureMetrics> {
    const { data } = await http.get<ApiResponse<FailureMetrics>>('/metrics/failures', {
      params: { windowMinutes },
    });
    return data.data;
  },

  // Fault Injection Lab (profile-gated on backend)
  async labBurst(count: number, priority?: JobPriority): Promise<LabActionSummary> {
    const { data } = await http.post<ApiResponse<LabActionSummary>>('/lab/jobs/burst', {
      count,
      ...(priority ? { priority } : {}),
    });
    return data.data;
  },

  async labRandomFailures(
    count: number,
    failureProbability: number,
    retryableProbability: number,
    maxRetries: number
  ): Promise<LabActionSummary> {
    const { data } = await http.post<ApiResponse<LabActionSummary>>('/lab/jobs/random-failures', {
      count,
      failureProbability,
      retryableProbability,
      maxRetries,
    });
    return data.data;
  },

  async labPriorityFlood(highCount: number, lowCount: number): Promise<LabActionSummary> {
    const { data } = await http.post<ApiResponse<LabActionSummary>>('/lab/jobs/high-priority-flood', {
      highCount,
      lowCount,
    });
    return data.data;
  },

  async labSetDelay(delayMs: number): Promise<{ previousDelayMs: number; currentDelayMs: number }> {
    const { data } = await http.post<ApiResponse<{ previousDelayMs: number; currentDelayMs: number }>>(
      '/lab/delay-profile',
      { delayMs }
    );
    return data.data;
  },

  async labSimulateCrash(workerId: string): Promise<{ workerId: string; status: string }> {
    const { data } = await http.post<ApiResponse<{ workerId: string; status: string }>>(
      `/lab/workers/${encodeURIComponent(workerId)}/simulate-crash`
    );
    return data.data;
  },
};

export function extractErrorMessage(err: unknown): string {
  if (axios.isAxiosError(err)) {
    const apiMsg = err.response?.data?.error?.message;
    if (typeof apiMsg === 'string' && apiMsg.length > 0) return apiMsg;
    return err.message;
  }
  return err instanceof Error ? err.message : 'Unexpected error';
}
