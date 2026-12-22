import { useCallback, useEffect, useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import { ArrowLeft } from 'lucide-react';
import { chronosApi, extractErrorMessage } from '../services/api';
import type { JobExecutionResponse, JobResponse, JobTimelineResponse } from '../types/chronos';
import { PriorityBadge, StatusBadge } from '../components/StatusBadge';

export function JobDetailsPage() {
  const { jobId } = useParams<{ jobId: string }>();
  const [job, setJob] = useState<JobResponse | null>(null);
  const [timeline, setTimeline] = useState<JobTimelineResponse | null>(null);
  const [executions, setExecutions] = useState<JobExecutionResponse[]>([]);
  const [error, setError] = useState<string | null>(null);

  const load = useCallback(async () => {
    if (!jobId) return;
    try {
      const [j, tl, ex] = await Promise.all([
        chronosApi.getJob(jobId),
        chronosApi.getTimeline(jobId),
        chronosApi.getExecutions(jobId),
      ]);
      setJob(j);
      setTimeline(tl);
      setExecutions(ex.data);
      setError(null);
    } catch (e) {
      setError(extractErrorMessage(e));
    }
  }, [jobId]);

  useEffect(() => {
    load();
    const timer = window.setInterval(load, 4_000);
    return () => window.clearInterval(timer);
  }, [load]);

  if (error) {
    return (
      <div className="space-y-4">
        <Link to="/jobs" className="inline-flex items-center gap-1.5 text-sm text-indigo-400">
          <ArrowLeft className="h-4 w-4" /> Back to Job Explorer
        </Link>
        <div className="rounded-lg border border-rose-800/70 bg-rose-950/50 p-4 text-sm text-rose-200">
          {error}
        </div>
      </div>
    );
  }

  if (!job) {
    return <div className="text-sm text-slate-400">Loading job details…</div>;
  }

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-start justify-between gap-4">
        <div>
          <Link to="/jobs" className="inline-flex items-center gap-1.5 text-xs text-indigo-400 hover:underline">
            <ArrowLeft className="h-3.5 w-3.5" /> Back to Job Explorer
          </Link>
          <div className="mt-2 flex flex-wrap items-center gap-3">
            <h1 className="font-mono text-xl font-semibold text-white">{job.jobId}</h1>
            <StatusBadge status={job.status} />
            <PriorityBadge priority={job.priority} />
          </div>
          <p className="mt-1 font-mono text-xs text-slate-400">
            {job.jobType} · fencing generation #{job.executionGeneration} · idempotency key: {job.idempotencyKey}
          </p>
        </div>

        <div className="flex gap-2">
          {(job.status === 'QUEUED' || job.status === 'RUNNING' || job.status === 'RETRY_WAIT') && (
            <button
              onClick={async () => { await chronosApi.cancelJob(job.jobId); await load(); }}
              className="rounded-lg border border-rose-700 px-3 py-1.5 text-sm text-rose-300 hover:bg-rose-950/60"
            >
              Cancel Job
            </button>
          )}
          {(job.status === 'FAILED' || job.status === 'DEAD_LETTER') && (
            <button
              onClick={async () => {
                if (job.status === 'DEAD_LETTER') await chronosApi.replayDeadLetter(job.jobId);
                else await chronosApi.retryJob(job.jobId);
                await load();
              }}
              className="rounded-lg bg-emerald-600 px-3 py-1.5 text-sm font-medium text-white hover:bg-emerald-500"
            >
              {job.status === 'DEAD_LETTER' ? 'Replay from DLQ' : 'Manual Retry'}
            </button>
          )}
        </div>
      </div>

      <div className="grid gap-6 lg:grid-cols-2">
        <div className="rounded-xl border border-slate-800/80 bg-surface-900 p-5">
          <h2 className="mb-4 text-sm font-semibold text-white">Lifecycle Timeline</h2>
          <ol className="relative space-y-4 border-l border-slate-700 pl-5">
            {timeline?.events.map((ev) => (
              <li key={ev.id} className="relative">
                <span className="absolute -left-[25px] top-1 h-2.5 w-2.5 rounded-full bg-indigo-500 ring-4 ring-surface-900" />
                <div className="flex flex-wrap items-center gap-2">
                  <span className="font-mono text-xs font-semibold text-white">{ev.eventType}</span>
                  {ev.toStatus && <StatusBadge status={ev.toStatus} />}
                  {ev.executionGeneration !== null && (
                    <span className="font-mono text-[10px] text-slate-500">gen #{ev.executionGeneration}</span>
                  )}
                </div>
                <p className="mt-1 text-xs text-slate-300">{ev.message}</p>
                <p className="mt-0.5 font-mono text-[10px] text-slate-500">
                  {new Date(ev.createdAt).toISOString()}
                  {ev.workerId ? ` · ${ev.workerId}` : ''}
                </p>
              </li>
            ))}
          </ol>
        </div>

        <div className="space-y-6">
          <div className="rounded-xl border border-slate-800/80 bg-surface-900 p-5">
            <h2 className="mb-3 text-sm font-semibold text-white">Payload</h2>
            <pre className="max-h-56 overflow-auto rounded-lg bg-surface-950 p-3 font-mono text-xs text-emerald-300">
              {JSON.stringify(job.payload, null, 2)}
            </pre>
          </div>

          <div className="rounded-xl border border-slate-800/80 bg-surface-900 p-5">
            <h2 className="mb-3 text-sm font-semibold text-white">Execution Metadata</h2>
            <dl className="grid grid-cols-2 gap-3 text-xs">
              <div><dt className="text-slate-500">Assigned Worker</dt><dd className="font-mono text-slate-200">{job.workerId ?? '—'}</dd></div>
              <div><dt className="text-slate-500">Retries</dt><dd className="font-mono text-slate-200">{job.retryCount} / {job.maxRetries}</dd></div>
              <div><dt className="text-slate-500">Timeout</dt><dd className="font-mono text-slate-200">{job.executionTimeoutMs} ms</dd></div>
              <div><dt className="text-slate-500">Last Error</dt><dd className="font-mono text-rose-300">{job.lastErrorCode ?? '—'}</dd></div>
            </dl>
          </div>
        </div>
      </div>

      <div className="overflow-hidden rounded-xl border border-slate-800/80 bg-surface-900">
        <div className="border-b border-slate-800/80 px-5 py-3.5 text-sm font-semibold text-white">
          Execution Attempts
        </div>
        <div className="overflow-x-auto">
          <table className="w-full text-left text-xs">
            <thead className="border-b border-slate-800/80 font-mono uppercase text-slate-400">
              <tr>
                <th className="px-4 py-3">Attempt</th>
                <th className="px-4 py-3">Fencing Gen</th>
                <th className="px-4 py-3">Worker</th>
                <th className="px-4 py-3">Status</th>
                <th className="px-4 py-3">Duration</th>
                <th className="px-4 py-3">Error / Note</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-800/60">
              {executions.length === 0 ? (
                <tr><td colSpan={6} className="px-4 py-6 text-center text-slate-500">No execution attempts yet.</td></tr>
              ) : (
                executions.map((ex) => (
                  <tr key={ex.id}>
                    <td className="px-4 py-3 font-mono">#{ex.attemptNumber}</td>
                    <td className="px-4 py-3 font-mono">
                      gen {ex.executionGeneration}
                      {ex.fencedOut && <span className="ml-2 rounded bg-amber-950 px-1.5 py-0.5 text-[10px] text-amber-300">FENCED_OUT</span>}
                    </td>
                    <td className="px-4 py-3 font-mono text-slate-300">{ex.workerId}</td>
                    <td className="px-4 py-3"><StatusBadge status={ex.status} /></td>
                    <td className="px-4 py-3 font-mono">{ex.durationMs !== null ? `${ex.durationMs} ms` : '—'}</td>
                    <td className="px-4 py-3 text-rose-300">{ex.errorMessage ?? '—'}</td>
                  </tr>
                ))
              )}
            </tbody>
          </table>
        </div>
      </div>
    </div>
  );
}
