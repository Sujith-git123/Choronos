import { useEffect, useState } from 'react';
import { AlertTriangle } from 'lucide-react';
import { chronosApi, extractErrorMessage } from '../services/api';
import type { WorkerResponse } from '../types/chronos';

export function FaultLabPage() {
  const [workers, setWorkers] = useState<WorkerResponse[]>([]);
  const [burstCount, setBurstCount] = useState(20);
  const [failProb, setFailProb] = useState(0.7);
  const [delayMs, setDelayMs] = useState(500);
  const [selectedWorker, setSelectedWorker] = useState('');
  const [logMessage, setLogMessage] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    chronosApi
      .listWorkers()
      .then((list) => {
        setWorkers(list);
        if (list.length > 0) setSelectedWorker(list[0].workerId);
      })
      .catch(() => {});
  }, []);

  const runAction = async (fn: () => Promise<string>) => {
    setError(null);
    setLogMessage(null);
    try {
      setLogMessage(await fn());
    } catch (e) {
      setError(extractErrorMessage(e));
    }
  };

  return (
    <div className="space-y-6">
      <div>
        <h1 className="text-2xl font-semibold tracking-tight text-white">Fault Injection Lab</h1>
        <p className="mt-1 text-sm text-slate-400">
          Isolated simulation controls tagged <code className="font-mono text-amber-300">_labSimulation=true</code>
        </p>
      </div>

      <div className="flex items-start gap-3 rounded-xl border border-amber-700/60 bg-amber-950/30 p-4 text-sm text-amber-200">
        <AlertTriangle className="mt-0.5 h-5 w-5 shrink-0 text-amber-400" />
        <div>
          These actions require <code className="font-mono">chronos.fault-injection.enabled=true</code> on the control plane
          (disabled by default in production profiles, returning HTTP 404).
        </div>
      </div>

      {logMessage && (
        <div className="rounded-lg border border-emerald-800/70 bg-emerald-950/40 px-4 py-3 font-mono text-xs text-emerald-300">
          {logMessage}
        </div>
      )}
      {error && (
        <div className="rounded-lg border border-rose-800/70 bg-rose-950/40 px-4 py-3 font-mono text-xs text-rose-300">
          {error}
        </div>
      )}

      <div className="grid gap-4 md:grid-cols-2">
        <div className="rounded-xl border border-slate-800/80 bg-surface-900 p-5">
          <h2 className="text-sm font-semibold text-white">Submit Job Burst</h2>
          <p className="mt-1 text-xs text-slate-400">Enqueue a mixed batch across all built-in job types.</p>
          <div className="mt-4 flex items-center gap-3">
            <input
              type="number"
              min={1}
              max={500}
              value={burstCount}
              onChange={(e) => setBurstCount(Number(e.target.value))}
              className="w-28 rounded-lg border border-slate-700 bg-surface-950 px-3 py-2 font-mono text-sm"
            />
            <button
              onClick={() =>
                runAction(async () => {
                  const res = await chronosApi.labBurst(burstCount);
                  return `Submitted burst of ${res.jobsSubmitted} simulated jobs.`;
                })
              }
              className="rounded-lg bg-indigo-600 px-4 py-2 text-sm font-medium text-white hover:bg-indigo-500"
            >
              Trigger Burst
            </button>
          </div>
        </div>

        <div className="rounded-xl border border-slate-800/80 bg-surface-900 p-5">
          <h2 className="text-sm font-semibold text-white">Trigger Random Failures</h2>
          <p className="mt-1 text-xs text-slate-400">Observe exponential backoff, jitter, and DLQ archival.</p>
          <div className="mt-4 flex items-center gap-3">
            <input
              type="number"
              step={0.1}
              min={0}
              max={1}
              value={failProb}
              onChange={(e) => setFailProb(Number(e.target.value))}
              className="w-28 rounded-lg border border-slate-700 bg-surface-950 px-3 py-2 font-mono text-sm"
            />
            <button
              onClick={() =>
                runAction(async () => {
                  const res = await chronosApi.labRandomFailures(10, failProb, 0.7, 2);
                  return `Submitted ${res.jobsSubmitted} random-failure jobs (pFail=${failProb}).`;
                })
              }
              className="rounded-lg bg-amber-600 px-4 py-2 text-sm font-medium text-white hover:bg-amber-500"
            >
              Inject Failures
            </button>
          </div>
        </div>

        <div className="rounded-xl border border-slate-800/80 bg-surface-900 p-5">
          <h2 className="text-sm font-semibold text-white">High-Priority Flood (Aging Test)</h2>
          <p className="mt-1 text-xs text-slate-400">Submits LOW + HIGH jobs together to observe anti-starvation.</p>
          <button
            onClick={() =>
              runAction(async () => {
                const res = await chronosApi.labPriorityFlood(15, 3);
                return `Flooded ${res.jobsSubmitted} jobs (15 HIGH + 3 LOW).`;
              })
            }
            className="mt-4 rounded-lg bg-sky-600 px-4 py-2 text-sm font-medium text-white hover:bg-sky-500"
          >
            Flood Priority Queue
          </button>
        </div>

        <div className="rounded-xl border border-slate-800/80 bg-surface-900 p-5">
          <h2 className="text-sm font-semibold text-white">Artificial Execution Delay</h2>
          <p className="mt-1 text-xs text-slate-400">Apply latency (ms) to subsequent simulated lab jobs.</p>
          <div className="mt-4 flex items-center gap-3">
            <input
              type="number"
              min={0}
              max={30000}
              step={100}
              value={delayMs}
              onChange={(e) => setDelayMs(Number(e.target.value))}
              className="w-28 rounded-lg border border-slate-700 bg-surface-950 px-3 py-2 font-mono text-sm"
            />
            <button
              onClick={() =>
                runAction(async () => {
                  const res = await chronosApi.labSetDelay(delayMs);
                  return `Updated delay profile: ${res.previousDelayMs}ms → ${res.currentDelayMs}ms.`;
                })
              }
              className="rounded-lg border border-slate-600 bg-surface-800 px-4 py-2 text-sm text-white hover:bg-surface-700"
            >
              Apply Delay
            </button>
          </div>
        </div>

        <div className="rounded-xl border border-rose-900/60 bg-surface-900 p-5 md:col-span-2">
          <h2 className="text-sm font-semibold text-rose-300">Simulate Worker Crash</h2>
          <p className="mt-1 text-xs text-slate-400">
            Expires the selected worker's heartbeat so the LeaseReaper marks it DEAD and recovers active leases.
          </p>
          <div className="mt-4 flex flex-wrap items-center gap-3">
            <select
              value={selectedWorker}
              onChange={(e) => setSelectedWorker(e.target.value)}
              className="min-w-64 rounded-lg border border-slate-700 bg-surface-950 px-3 py-2 font-mono text-sm"
            >
              {workers.length === 0 && <option value="">No workers available</option>}
              {workers.map((w) => (
                <option key={w.workerId} value={w.workerId}>
                  {w.workerId} ({w.status})
                </option>
              ))}
            </select>
            <button
              disabled={!selectedWorker}
              onClick={() =>
                runAction(async () => {
                  const res = await chronosApi.labSimulateCrash(selectedWorker);
                  return `Simulated crash for ${res.workerId} (status=${res.status}).`;
                })
              }
              className="rounded-lg bg-rose-700 px-4 py-2 text-sm font-medium text-white hover:bg-rose-600 disabled:opacity-40"
            >
              Simulate Crash
            </button>
          </div>
        </div>
      </div>
    </div>
  );
}
