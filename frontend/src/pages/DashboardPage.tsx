import { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { Area, AreaChart, CartesianGrid, ResponsiveContainer, Tooltip, XAxis, YAxis } from 'recharts';
import { chronosApi } from '../services/api';
import type { JobResponse, OverviewMetrics, ThroughputBucket } from '../types/chronos';
import { PriorityBadge, StatusBadge, formatRelativeTime } from '../components/StatusBadge';

export function DashboardPage({ liveOverview }: { liveOverview: OverviewMetrics | null }) {
  const [overview, setOverview] = useState<OverviewMetrics | null>(liveOverview);
  const [throughput, setThroughput] = useState<ThroughputBucket[]>([]);
  const [recentJobs, setRecentJobs] = useState<JobResponse[]>([]);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    if (liveOverview) setOverview(liveOverview);
  }, [liveOverview]);

  useEffect(() => {
    let active = true;
    const load = async () => {
      try {
        const [ov, tp, jobs] = await Promise.all([
          chronosApi.getOverview(),
          chronosApi.getThroughput(30, 60),
          chronosApi.listJobs({ page: 0, size: 8 }),
        ]);
        if (!active) return;
        setOverview(ov);
        setThroughput(tp);
        setRecentJobs(jobs.data);
        setError(null);
      } catch (e) {
        if (active) setError('Unable to reach control-plane API at /api/v1');
      }
    };
    load();
    const timer = window.setInterval(load, 5_000);
    return () => {
      active = false;
      window.clearInterval(timer);
    };
  }, []);

  const kpis = [
    { label: 'Total Jobs', value: overview?.totalJobs ?? '—', accent: 'text-white' },
    { label: 'Running', value: overview?.runningJobs ?? '—', accent: 'text-indigo-400' },
    { label: 'Completed', value: overview?.completedJobs ?? '—', accent: 'text-emerald-400' },
    { label: 'Failed / DLQ', value: overview ? overview.failedJobs + overview.deadLetterJobs : '—', accent: 'text-rose-400' },
    { label: 'Active Workers', value: overview ? `${overview.activeWorkers} / ${overview.totalWorkers}` : '—', accent: 'text-cyan-400' },
    { label: 'Queue Depth', value: overview?.queueDepth ?? '—', accent: 'text-amber-400' },
    { label: 'Throughput', value: overview ? `${overview.currentThroughputPerSec} /s` : '—', accent: 'text-emerald-300' },
    { label: 'Avg Latency', value: overview ? `${overview.avgLatencyMs} ms` : '—', accent: 'text-slate-200' },
  ];

  const chartData = throughput.map((b) => ({
    time: new Date(b.bucketStart).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' }),
    submitted: b.submitted,
    completed: b.completed,
    failed: b.failed,
  }));

  return (
    <div className="space-y-6">
      <div className="flex items-end justify-between">
        <div>
          <h1 className="text-2xl font-semibold tracking-tight text-white">Cluster Overview</h1>
          <p className="mt-1 text-sm text-slate-400">
            Live state from PostgreSQL and distributed worker heartbeats
          </p>
        </div>
        <Link
          to="/jobs"
          className="rounded-lg bg-indigo-600 px-4 py-2 text-sm font-medium text-white transition hover:bg-indigo-500"
        >
          Open Job Explorer
        </Link>
      </div>

      {error && (
        <div className="rounded-lg border border-rose-800/70 bg-rose-950/50 px-4 py-3 text-sm text-rose-200">
          {error}
        </div>
      )}

      <div className="grid grid-cols-2 gap-4 md:grid-cols-4">
        {kpis.map((k) => (
          <div key={k.label} className="rounded-xl border border-slate-800/80 bg-surface-900 p-4">
            <div className="font-mono text-[11px] uppercase tracking-wider text-slate-400">{k.label}</div>
            <div className={`mt-2 font-mono text-2xl font-semibold ${k.accent}`}>{k.value}</div>
          </div>
        ))}
      </div>

      <div className="rounded-xl border border-slate-800/80 bg-surface-900 p-5">
        <div className="mb-4 flex items-center justify-between">
          <h2 className="text-sm font-semibold text-white">Throughput (last 30 minutes)</h2>
          <span className="font-mono text-[11px] text-slate-400">1-minute buckets</span>
        </div>
        <div className="h-64">
          <ResponsiveContainer width="100%" height="100%">
            <AreaChart data={chartData}>
              <CartesianGrid strokeDasharray="3 3" stroke="#1f2838" />
              <XAxis dataKey="time" stroke="#64748b" fontSize={11} />
              <YAxis stroke="#64748b" fontSize={11} allowDecimals={false} />
              <Tooltip
                contentStyle={{ backgroundColor: '#0f131b', borderColor: '#334155', fontSize: '12px' }}
              />
              <Area type="monotone" dataKey="submitted" stroke="#38bdf8" fill="#0ea5e922" strokeWidth={2} />
              <Area type="monotone" dataKey="completed" stroke="#34d399" fill="#10b98122" strokeWidth={2} />
              <Area type="monotone" dataKey="failed" stroke="#fb7185" fill="#f43f5e22" strokeWidth={2} />
            </AreaChart>
          </ResponsiveContainer>
        </div>
      </div>

      <div className="rounded-xl border border-slate-800/80 bg-surface-900">
        <div className="flex items-center justify-between border-b border-slate-800/80 px-5 py-3.5">
          <h2 className="text-sm font-semibold text-white">Recent Jobs</h2>
          <Link to="/jobs" className="text-xs text-indigo-400 hover:text-indigo-300">
            View all →
          </Link>
        </div>
        <div className="overflow-x-auto">
          <table className="w-full text-left text-sm">
            <thead className="border-b border-slate-800/80 font-mono text-[11px] uppercase text-slate-400">
              <tr>
                <th className="px-5 py-3">Job ID</th>
                <th className="px-5 py-3">Type</th>
                <th className="px-5 py-3">Priority</th>
                <th className="px-5 py-3">Status</th>
                <th className="px-5 py-3">Worker</th>
                <th className="px-5 py-3">Retries</th>
                <th className="px-5 py-3">Created</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-800/60">
              {recentJobs.length === 0 ? (
                <tr>
                  <td colSpan={7} className="px-5 py-8 text-center text-slate-500">
                    No jobs submitted yet. Use Job Explorer or Fault Lab to submit work.
                  </td>
                </tr>
              ) : (
                recentJobs.map((job) => (
                  <tr key={job.jobId} className="hover:bg-surface-800/50">
                    <td className="px-5 py-3 font-mono text-xs">
                      <Link to={`/jobs/${job.jobId}`} className="text-indigo-400 hover:underline">
                        {job.jobId.slice(0, 8)}…
                      </Link>
                    </td>
                    <td className="px-5 py-3 font-mono text-xs text-slate-200">{job.jobType}</td>
                    <td className="px-5 py-3"><PriorityBadge priority={job.priority} /></td>
                    <td className="px-5 py-3"><StatusBadge status={job.status} /></td>
                    <td className="px-5 py-3 font-mono text-xs text-slate-400">{job.workerId ?? '—'}</td>
                    <td className="px-5 py-3 font-mono text-xs text-slate-300">
                      {job.retryCount}/{job.maxRetries}
                    </td>
                    <td className="px-5 py-3 text-xs text-slate-400">{formatRelativeTime(job.createdAt)}</td>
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
