import type { JobPriority, JobStatus } from '../types/chronos';

const STATUS_STYLES: Record<string, string> = {
  CREATED: 'bg-slate-800 text-slate-300 border-slate-700',
  QUEUED: 'bg-sky-950/70 text-sky-300 border-sky-800/70',
  RUNNING: 'bg-indigo-950/80 text-indigo-300 border-indigo-700/70',
  COMPLETED: 'bg-emerald-950/70 text-emerald-300 border-emerald-800/70',
  FAILED: 'bg-rose-950/70 text-rose-300 border-rose-800/70',
  RETRY_WAIT: 'bg-amber-950/70 text-amber-300 border-amber-800/70',
  CANCEL_REQUESTED: 'bg-orange-950/70 text-orange-300 border-orange-800/70',
  CANCELLED: 'bg-zinc-900 text-zinc-400 border-zinc-700',
  DEAD_LETTER: 'bg-red-950/80 text-red-300 border-red-700/80',
  ACTIVE: 'bg-emerald-950/70 text-emerald-300 border-emerald-800/70',
  DRAINING: 'bg-amber-950/70 text-amber-300 border-amber-800/70',
  STOPPED: 'bg-zinc-900 text-zinc-400 border-zinc-700',
  DEAD: 'bg-red-950/80 text-red-300 border-red-700/80',
  STARTING: 'bg-sky-950/70 text-sky-300 border-sky-800/70',
};

const PRIORITY_STYLES: Record<JobPriority, string> = {
  HIGH: 'bg-rose-950/60 text-rose-300 border-rose-800/60',
  MEDIUM: 'bg-amber-950/60 text-amber-300 border-amber-800/60',
  LOW: 'bg-slate-800/80 text-slate-300 border-slate-700',
};

export function StatusBadge({ status }: { status: JobStatus | string }) {
  const cls = STATUS_STYLES[status] ?? 'bg-slate-800 text-slate-300 border-slate-700';
  return (
    <span className={`inline-flex items-center gap-1.5 rounded border px-2 py-0.5 font-mono text-[11px] font-medium tracking-wide ${cls}`}>
      {status === 'RUNNING' && <span className="h-1.5 w-1.5 animate-pulse rounded-full bg-indigo-400" />}
      {status === 'ACTIVE' && <span className="h-1.5 w-1.5 rounded-full bg-emerald-400" />}
      {status}
    </span>
  );
}

export function PriorityBadge({ priority }: { priority: JobPriority }) {
  return (
    <span className={`inline-flex items-center rounded border px-2 py-0.5 font-mono text-[11px] font-medium ${PRIORITY_STYLES[priority]}`}>
      {priority}
    </span>
  );
}

export function formatRelativeTime(iso: string | null): string {
  if (!iso) return '—';
  const diffSec = Math.max(0, Math.round((Date.now() - new Date(iso).getTime()) / 1000));
  if (diffSec < 60) return `${diffSec}s ago`;
  if (diffSec < 3600) return `${Math.floor(diffSec / 60)}m ago`;
  return `${Math.floor(diffSec / 3600)}h ago`;
}
