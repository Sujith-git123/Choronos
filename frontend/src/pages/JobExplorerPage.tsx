import { useCallback, useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { Plus, RefreshCw, X } from 'lucide-react';
import { chronosApi, extractErrorMessage } from '../services/api';
import { JOB_TYPES, type JobPriority, type JobResponse, type JobStatus } from '../types/chronos';
import { PriorityBadge, StatusBadge, formatRelativeTime } from '../components/StatusBadge';

const STATUSES: JobStatus[] = [
  'QUEUED', 'RUNNING', 'COMPLETED', 'RETRY_WAIT', 'CANCEL_REQUESTED', 'CANCELLED', 'FAILED', 'DEAD_LETTER',
];

const DEFAULT_PAYLOADS: Record<string, string> = {
  EMAIL_SIMULATION: JSON.stringify({ to: 'engineer@chronos.io', subject: 'Hello', simulateDelayMs: 250 }, null, 2),
  REPORT_GENERATION: JSON.stringify({ reportName: 'quarterly-summary', rows: 5000, simulateDelayMs: 400 }, null, 2),
  DATA_PROCESSING: JSON.stringify({ records: 50000 }, null, 2),
  IMAGE_PROCESSING: JSON.stringify({ width: 128, height: 128, filter: 'BOX_BLUR' }, null, 2),
  LONG_RUNNING: JSON.stringify({ steps: 10, stepDurationMs: 500 }, null, 2),
  RANDOM_FAILURE: JSON.stringify({ failureProbability: 0.7, retryableProbability: 0.8 }, null, 2),
};

export function JobExplorerPage() {
  const [jobs, setJobs] = useState<JobResponse[]>([]);
  const [page, setPage] = useState(0);
  const [totalPages, setTotalPages] = useState(0);
  const [statusFilter, setStatusFilter] = useState<JobStatus | ''>('');
  const [priorityFilter, setPriorityFilter] = useState<JobPriority | ''>('');
  const [typeFilter, setTypeFilter] = useState('');
  const [error, setError] = useState<string | null>(null);
  const [modalOpen, setModalOpen] = useState(false);

  const [jobType, setJobType] = useState<string>(JOB_TYPES[0]);
  const [priority, setPriority] = useState<JobPriority>('MEDIUM');
  const [maxRetries, setMaxRetries] = useState(3);
  const [timeoutMs, setTimeoutMs] = useState(30000);
  const [payloadText, setPayloadText] = useState(DEFAULT_PAYLOADS[JOB_TYPES[0]]);
  const [submitting, setSubmitting] = useState(false);

  const loadJobs = useCallback(async () => {
    try {
      const res = await chronosApi.listJobs({
        status: statusFilter,
        priority: priorityFilter,
        jobType: typeFilter || undefined,
        page,
        size: 15,
      });
      setJobs(res.data);
      setTotalPages(res.page.totalPages);
      setError(null);
    } catch (e) {
      setError(extractErrorMessage(e));
    }
  }, [statusFilter, priorityFilter, typeFilter, page]);

  useEffect(() => {
    loadJobs();
    const timer = window.setInterval(loadJobs, 5_000);
    return () => window.clearInterval(timer);
  }, [loadJobs]);

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    setSubmitting(true);
    try {
      const parsed = JSON.parse(payloadText);
      await chronosApi.submitJob({
        jobType,
        payload: parsed,
        priority,
        maxRetries,
        executionTimeoutMs: timeoutMs,
      });
      setModalOpen(false);
      await loadJobs();
    } catch (err) {
      setError(extractErrorMessage(err));
    } finally {
      setSubmitting(false);
    }
  };

  const handleCancel = async (jobId: string) => {
    try {
      await chronosApi.cancelJob(jobId);
      await loadJobs();
    } catch (err) {
      setError(extractErrorMessage(err));
    }
  };

  const handleRetry = async (jobId: string) => {
    try {
      await chronosApi.retryJob(jobId);
      await loadJobs();
    } catch (err) {
      setError(extractErrorMessage(err));
    }
  };

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-end justify-between gap-4">
        <div>
          <h1 className="text-2xl font-semibold tracking-tight text-white">Job Explorer</h1>
          <p className="mt-1 text-sm text-slate-400">Filter, submit, cancel, and replay distributed jobs</p>
        </div>
        <div className="flex gap-2">
          <button
            onClick={loadJobs}
            className="inline-flex items-center gap-1.5 rounded-lg border border-slate-700 bg-surface-900 px-3 py-2 text-sm text-slate-200 hover:bg-surface-800"
          >
            <RefreshCw className="h-4 w-4" /> Refresh
          </button>
          <button
            onClick={() => setModalOpen(true)}
            className="inline-flex items-center gap-1.5 rounded-lg bg-indigo-600 px-4 py-2 text-sm font-medium text-white hover:bg-indigo-500"
          >
            <Plus className="h-4 w-4" /> Submit Job
          </button>
        </div>
      </div>

      {error && (
        <div className="rounded-lg border border-rose-800/70 bg-rose-950/50 px-4 py-3 text-sm text-rose-200">
          {error}
        </div>
      )}

      <div className="flex flex-wrap gap-3 rounded-xl border border-slate-800/80 bg-surface-900 p-4">
        <select
          value={statusFilter}
          onChange={(e) => { setStatusFilter(e.target.value as JobStatus | ''); setPage(0); }}
          className="rounded-lg border border-slate-700 bg-surface-950 px-3 py-1.5 text-sm text-slate-200"
        >
          <option value="">All Statuses</option>
          {STATUSES.map((s) => <option key={s} value={s}>{s}</option>)}
        </select>

        <select
          value={priorityFilter}
          onChange={(e) => { setPriorityFilter(e.target.value as JobPriority | ''); setPage(0); }}
          className="rounded-lg border border-slate-700 bg-surface-950 px-3 py-1.5 text-sm text-slate-200"
        >
          <option value="">All Priorities</option>
          <option value="HIGH">HIGH</option>
          <option value="MEDIUM">MEDIUM</option>
          <option value="LOW">LOW</option>
        </select>

        <select
          value={typeFilter}
          onChange={(e) => { setTypeFilter(e.target.value); setPage(0); }}
          className="rounded-lg border border-slate-700 bg-surface-950 px-3 py-1.5 text-sm text-slate-200"
        >
          <option value="">All Job Types</option>
          {JOB_TYPES.map((t) => <option key={t} value={t}>{t}</option>)}
        </select>
      </div>

      <div className="overflow-hidden rounded-xl border border-slate-800/80 bg-surface-900">
        <div className="overflow-x-auto">
          <table className="w-full text-left text-sm">
            <thead className="border-b border-slate-800/80 font-mono text-[11px] uppercase text-slate-400">
              <tr>
                <th className="px-4 py-3">Job ID</th>
                <th className="px-4 py-3">Type</th>
                <th className="px-4 py-3">Priority</th>
                <th className="px-4 py-3">Status</th>
                <th className="px-4 py-3">Worker</th>
                <th className="px-4 py-3">Gen</th>
                <th className="px-4 py-3">Retries</th>
                <th className="px-4 py-3">Created</th>
                <th className="px-4 py-3 text-right">Actions</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-800/60">
              {jobs.length === 0 ? (
                <tr>
                  <td colSpan={9} className="px-4 py-10 text-center text-slate-500">
                    No matching jobs found.
                  </td>
                </tr>
              ) : (
                jobs.map((job) => (
                  <tr key={job.jobId} className="hover:bg-surface-800/50">
                    <td className="px-4 py-3 font-mono text-xs">
                      <Link to={`/jobs/${job.jobId}`} className="text-indigo-400 hover:underline">
                        {job.jobId.slice(0, 8)}…
                      </Link>
                    </td>
                    <td className="px-4 py-3 font-mono text-xs">{job.jobType}</td>
                    <td className="px-4 py-3"><PriorityBadge priority={job.priority} /></td>
                    <td className="px-4 py-3"><StatusBadge status={job.status} /></td>
                    <td className="px-4 py-3 font-mono text-xs text-slate-400">{job.workerId ?? '—'}</td>
                    <td className="px-4 py-3 font-mono text-xs text-slate-400">#{job.executionGeneration}</td>
                    <td className="px-4 py-3 font-mono text-xs">{job.retryCount}/{job.maxRetries}</td>
                    <td className="px-4 py-3 text-xs text-slate-400">{formatRelativeTime(job.createdAt)}</td>
                    <td className="px-4 py-3 text-right">
                      <div className="inline-flex gap-2">
                        {(job.status === 'QUEUED' || job.status === 'RUNNING' || job.status === 'RETRY_WAIT') && (
                          <button
                            onClick={() => handleCancel(job.jobId)}
                            className="rounded border border-rose-800/70 px-2 py-1 text-xs text-rose-300 hover:bg-rose-950/60"
                          >
                            Cancel
                          </button>
                        )}
                        {(job.status === 'FAILED' || job.status === 'DEAD_LETTER') && (
                          <button
                            onClick={() => handleRetry(job.jobId)}
                            className="rounded border border-emerald-800/70 px-2 py-1 text-xs text-emerald-300 hover:bg-emerald-950/60"
                          >
                            Retry
                          </button>
                        )}
                      </div>
                    </td>
                  </tr>
                ))
              )}
            </tbody>
          </table>
        </div>

        <div className="flex items-center justify-between border-t border-slate-800/80 px-4 py-3 text-xs text-slate-400">
          <span>Page {page + 1} of {Math.max(1, totalPages)}</span>
          <div className="flex gap-2">
            <button
              disabled={page === 0}
              onClick={() => setPage((p) => Math.max(0, p - 1))}
              className="rounded border border-slate-700 px-3 py-1 disabled:opacity-40"
            >
              Prev
            </button>
            <button
              disabled={page + 1 >= totalPages}
              onClick={() => setPage((p) => p + 1)}
              className="rounded border border-slate-700 px-3 py-1 disabled:opacity-40"
            >
              Next
            </button>
          </div>
        </div>
      </div>

      {modalOpen && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/70 p-4">
          <div className="w-full max-w-lg rounded-xl border border-slate-700 bg-surface-900 p-6 shadow-2xl">
            <div className="mb-4 flex items-center justify-between">
              <h2 className="text-lg font-semibold text-white">Submit New Job</h2>
              <button onClick={() => setModalOpen(false)} className="text-slate-400 hover:text-white">
                <X className="h-5 w-5" />
              </button>
            </div>
            <form onSubmit={handleSubmit} className="space-y-4">
              <div className="grid grid-cols-2 gap-3">
                <label className="block text-xs text-slate-400">
                  Job Type
                  <select
                    value={jobType}
                    onChange={(e) => {
                      setJobType(e.target.value);
                      setPayloadText(DEFAULT_PAYLOADS[e.target.value] ?? '{}');
                    }}
                    className="mt-1 w-full rounded-lg border border-slate-700 bg-surface-950 px-3 py-2 text-sm text-white"
                  >
                    {JOB_TYPES.map((t) => <option key={t} value={t}>{t}</option>)}
                  </select>
                </label>
                <label className="block text-xs text-slate-400">
                  Priority
                  <select
                    value={priority}
                    onChange={(e) => setPriority(e.target.value as JobPriority)}
                    className="mt-1 w-full rounded-lg border border-slate-700 bg-surface-950 px-3 py-2 text-sm text-white"
                  >
                    <option value="HIGH">HIGH</option>
                    <option value="MEDIUM">MEDIUM</option>
                    <option value="LOW">LOW</option>
                  </select>
                </label>
                <label className="block text-xs text-slate-400">
                  Max Retries
                  <input
                    type="number"
                    min={0}
                    max={10}
                    value={maxRetries}
                    onChange={(e) => setMaxRetries(Number(e.target.value))}
                    className="mt-1 w-full rounded-lg border border-slate-700 bg-surface-950 px-3 py-2 text-sm text-white"
                  />
                </label>
                <label className="block text-xs text-slate-400">
                  Timeout (ms)
                  <input
                    type="number"
                    min={100}
                    max={3600000}
                    value={timeoutMs}
                    onChange={(e) => setTimeoutMs(Number(e.target.value))}
                    className="mt-1 w-full rounded-lg border border-slate-700 bg-surface-950 px-3 py-2 text-sm text-white"
                  />
                </label>
              </div>
              <label className="block text-xs text-slate-400">
                JSON Payload
                <textarea
                  rows={6}
                  value={payloadText}
                  onChange={(e) => setPayloadText(e.target.value)}
                  className="mt-1 w-full rounded-lg border border-slate-700 bg-surface-950 px-3 py-2 font-mono text-xs text-emerald-300"
                />
              </label>
              <div className="flex justify-end gap-2 pt-2">
                <button
                  type="button"
                  onClick={() => setModalOpen(false)}
                  className="rounded-lg border border-slate-700 px-4 py-2 text-sm text-slate-300"
                >
                  Cancel
                </button>
                <button
                  type="submit"
                  disabled={submitting}
                  className="rounded-lg bg-indigo-600 px-4 py-2 text-sm font-medium text-white hover:bg-indigo-500 disabled:opacity-50"
                >
                  {submitting ? 'Submitting…' : 'Submit Job'}
                </button>
              </div>
            </form>
          </div>
        </div>
      )}
    </div>
  );
}
