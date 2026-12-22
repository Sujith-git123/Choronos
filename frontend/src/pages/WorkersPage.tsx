import { useEffect, useState } from 'react';
import { Cpu } from 'lucide-react';
import { chronosApi, extractErrorMessage } from '../services/api';
import type { WorkerResponse } from '../types/chronos';
import { StatusBadge, formatRelativeTime } from '../components/StatusBadge';

export function WorkersPage() {
  const [workers, setWorkers] = useState<WorkerResponse[]>([]);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    let active = true;
    const load = async () => {
      try {
        const list = await chronosApi.listWorkers();
        if (active) {
          setWorkers(list);
          setError(null);
        }
      } catch (e) {
        if (active) setError(extractErrorMessage(e));
      }
    };
    load();
    const timer = window.setInterval(load, 4_000);
    return () => {
      active = false;
      window.clearInterval(timer);
    };
  }, []);

  return (
    <div className="space-y-6">
      <div>
        <h1 className="text-2xl font-semibold tracking-tight text-white">Worker Fleet</h1>
        <p className="mt-1 text-sm text-slate-400">
          Independent JVM execution nodes, bounded thread pools, and heartbeat health
        </p>
      </div>

      {error && (
        <div className="rounded-lg border border-rose-800/70 bg-rose-950/50 px-4 py-3 text-sm text-rose-200">
          {error}
        </div>
      )}

      {workers.length === 0 ? (
        <div className="rounded-xl border border-dashed border-slate-700 bg-surface-900 p-12 text-center">
          <Cpu className="mx-auto h-10 w-10 text-slate-600" />
          <p className="mt-3 text-sm text-slate-400">No worker nodes registered yet.</p>
          <p className="mt-1 font-mono text-xs text-slate-500">
            Start workers via docker compose or chronos-worker-app.
          </p>
        </div>
      ) : (
        <div className="grid gap-4 md:grid-cols-2 xl:grid-cols-3">
          {workers.map((w) => (
            <div key={w.workerId} className="rounded-xl border border-slate-800/80 bg-surface-900 p-5">
              <div className="flex items-start justify-between">
                <div>
                  <div className="font-mono text-sm font-semibold text-white">{w.workerId}</div>
                  <div className="mt-0.5 font-mono text-xs text-slate-400">
                    {w.hostname} · pid {w.pid}
                  </div>
                </div>
                <StatusBadge status={w.status} />
              </div>

              <div className="mt-4">
                <div className="flex justify-between font-mono text-xs text-slate-400">
                  <span>Pool Utilization</span>
                  <span>{w.utilizationPct}% ({w.activeThreads}/{w.poolMaxSize})</span>
                </div>
                <div className="mt-1.5 h-2 w-full overflow-hidden rounded-full bg-surface-800">
                  <div
                    className="h-full rounded-full bg-indigo-500 transition-all"
                    style={{ width: `${Math.min(100, w.utilizationPct)}%` }}
                  />
                </div>
              </div>

              <div className="mt-4 grid grid-cols-3 gap-2 text-center">
                <div className="rounded-lg bg-surface-950 p-2.5">
                  <div className="font-mono text-[10px] uppercase text-slate-500">Queued</div>
                  <div className="mt-1 font-mono text-sm font-semibold text-amber-400">
                    {w.queuedTasks}/{w.queueCapacity}
                  </div>
                </div>
                <div className="rounded-lg bg-surface-950 p-2.5">
                  <div className="font-mono text-[10px] uppercase text-slate-500">Completed</div>
                  <div className="mt-1 font-mono text-sm font-semibold text-emerald-400">
                    {w.completedTasks}
                  </div>
                </div>
                <div className="rounded-lg bg-surface-950 p-2.5">
                  <div className="font-mono text-[10px] uppercase text-slate-500">Failed</div>
                  <div className="mt-1 font-mono text-sm font-semibold text-rose-400">
                    {w.failedTasks}
                  </div>
                </div>
              </div>

              <div className="mt-4 flex items-center justify-between border-t border-slate-800/80 pt-3 font-mono text-[11px] text-slate-400">
                <span>Capacity left: {w.availableCapacity}</span>
                <span>HB: {formatRelativeTime(w.lastHeartbeatAt)}</span>
              </div>
            </div>
          ))}
        </div>
      )}
    </div>
  );
}
