import { useEffect, useState } from 'react';
import {
  Bar,
  BarChart,
  CartesianGrid,
  Legend,
  Line,
  LineChart,
  ResponsiveContainer,
  Tooltip,
  XAxis,
  YAxis,
} from 'recharts';
import { chronosApi, extractErrorMessage } from '../services/api';
import type { FailureMetrics, LatencyMetrics, ThroughputBucket } from '../types/chronos';

export function AnalyticsPage() {
  const [throughput, setThroughput] = useState<ThroughputBucket[]>([]);
  const [latency, setLatency] = useState<LatencyMetrics | null>(null);
  const [failures, setFailures] = useState<FailureMetrics | null>(null);
  const [windowMin, setWindowMin] = useState(60);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    let active = true;
    const load = async () => {
      try {
        const [tp, lat, fail] = await Promise.all([
          chronosApi.getThroughput(windowMin, 60),
          chronosApi.getLatency(windowMin),
          chronosApi.getFailures(windowMin),
        ]);
        if (!active) return;
        setThroughput(tp);
        setLatency(lat);
        setFailures(fail);
        setError(null);
      } catch (e) {
        if (active) setError(extractErrorMessage(e));
      }
    };
    load();
    const timer = window.setInterval(load, 8_000);
    return () => {
      active = false;
      window.clearInterval(timer);
    };
  }, [windowMin]);

  const tpData = throughput.map((b) => ({
    time: new Date(b.bucketStart).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' }),
    submitted: b.submitted,
    completed: b.completed,
    failed: b.failed,
    retried: b.retried,
  }));

  const latencyBars = latency
    ? [
        { metric: 'Avg', ms: latency.avgMs },
        { metric: 'p50', ms: latency.p50Ms },
        { metric: 'p95', ms: latency.p95Ms },
        { metric: 'p99', ms: latency.p99Ms },
        { metric: 'Max', ms: latency.maxMs },
      ]
    : [];

  const errorClassData = failures
    ? Object.entries(failures.failuresByErrorClass).map(([name, count]) => ({ name, count }))
    : [];

  return (
    <div className="space-y-6">
      <div className="flex items-end justify-between">
        <div>
          <h1 className="text-2xl font-semibold tracking-tight text-white">Performance Analytics</h1>
          <p className="mt-1 text-sm text-slate-400">
            Real execution metrics, latency percentiles, and failure distributions
          </p>
        </div>
        <select
          value={windowMin}
          onChange={(e) => setWindowMin(Number(e.target.value))}
          className="rounded-lg border border-slate-700 bg-surface-900 px-3 py-2 text-sm text-slate-200"
        >
          <option value={15}>Last 15m</option>
          <option value={60}>Last 60m</option>
          <option value={360}>Last 6h</option>
        </select>
      </div>

      {error && (
        <div className="rounded-lg border border-rose-800/70 bg-rose-950/50 px-4 py-3 text-sm text-rose-200">
          {error}
        </div>
      )}

      <div className="grid grid-cols-2 gap-4 md:grid-cols-4">
        <div className="rounded-xl border border-slate-800/80 bg-surface-900 p-4">
          <div className="font-mono text-[11px] uppercase text-slate-400">Failure Rate</div>
          <div className="mt-2 font-mono text-2xl font-semibold text-rose-400">
            {failures ? `${failures.failureRatePct}%` : '—'}
          </div>
        </div>
        <div className="rounded-xl border border-slate-800/80 bg-surface-900 p-4">
          <div className="font-mono text-[11px] uppercase text-slate-400">Retry Rate</div>
          <div className="mt-2 font-mono text-2xl font-semibold text-amber-400">
            {failures ? `${failures.retryRatePct}%` : '—'}
          </div>
        </div>
        <div className="rounded-xl border border-slate-800/80 bg-surface-900 p-4">
          <div className="font-mono text-[11px] uppercase text-slate-400">Fenced-Out Writes</div>
          <div className="mt-2 font-mono text-2xl font-semibold text-cyan-400">
            {failures?.fencedOutExecutions ?? '—'}
          </div>
        </div>
        <div className="rounded-xl border border-slate-800/80 bg-surface-900 p-4">
          <div className="font-mono text-[11px] uppercase text-slate-400">Lease Expirations</div>
          <div className="mt-2 font-mono text-2xl font-semibold text-orange-400">
            {failures?.leaseExpiredEvents ?? '—'}
          </div>
        </div>
      </div>

      <div className="rounded-xl border border-slate-800/80 bg-surface-900 p-5">
        <h2 className="mb-4 text-sm font-semibold text-white">Jobs Processed & Retried Over Time</h2>
        <div className="h-72">
          <ResponsiveContainer width="100%" height="100%">
            <LineChart data={tpData}>
              <CartesianGrid strokeDasharray="3 3" stroke="#1f2838" />
              <XAxis dataKey="time" stroke="#64748b" fontSize={11} />
              <YAxis stroke="#64748b" fontSize={11} allowDecimals={false} />
              <Tooltip contentStyle={{ backgroundColor: '#0f131b', borderColor: '#334155', fontSize: '12px' }} />
              <Legend />
              <Line type="monotone" dataKey="submitted" stroke="#38bdf8" dot={false} strokeWidth={2} />
              <Line type="monotone" dataKey="completed" stroke="#34d399" dot={false} strokeWidth={2} />
              <Line type="monotone" dataKey="retried" stroke="#fbbf24" dot={false} strokeWidth={2} />
              <Line type="monotone" dataKey="failed" stroke="#fb7185" dot={false} strokeWidth={2} />
            </LineChart>
          </ResponsiveContainer>
        </div>
      </div>

      <div className="grid gap-6 lg:grid-cols-2">
        <div className="rounded-xl border border-slate-800/80 bg-surface-900 p-5">
          <h2 className="mb-4 text-sm font-semibold text-white">
            Execution Latency Percentiles ({latency?.sampleCount ?? 0} samples)
          </h2>
          <div className="h-64">
            <ResponsiveContainer width="100%" height="100%">
              <BarChart data={latencyBars}>
                <CartesianGrid strokeDasharray="3 3" stroke="#1f2838" />
                <XAxis dataKey="metric" stroke="#64748b" fontSize={12} />
                <YAxis stroke="#64748b" fontSize={11} unit="ms" />
                <Tooltip contentStyle={{ backgroundColor: '#0f131b', borderColor: '#334155', fontSize: '12px' }} />
                <Bar dataKey="ms" fill="#6366f1" radius={[4, 4, 0, 0]} />
              </BarChart>
            </ResponsiveContainer>
          </div>
        </div>

        <div className="rounded-xl border border-slate-800/80 bg-surface-900 p-5">
          <h2 className="mb-4 text-sm font-semibold text-white">Failures by Error Class</h2>
          {errorClassData.length === 0 ? (
            <div className="flex h-64 items-center justify-center text-sm text-slate-500">
              No failures recorded in selected window.
            </div>
          ) : (
            <div className="h-64">
              <ResponsiveContainer width="100%" height="100%">
                <BarChart data={errorClassData} layout="vertical">
                  <CartesianGrid strokeDasharray="3 3" stroke="#1f2838" />
                  <XAxis type="number" stroke="#64748b" fontSize={11} allowDecimals={false} />
                  <YAxis type="category" dataKey="name" stroke="#94a3b8" fontSize={11} width={150} />
                  <Tooltip contentStyle={{ backgroundColor: '#0f131b', borderColor: '#334155', fontSize: '12px' }} />
                  <Bar dataKey="count" fill="#f43f5e" radius={[0, 4, 4, 0]} />
                </BarChart>
              </ResponsiveContainer>
            </div>
          )}
        </div>
      </div>
    </div>
  );
}
