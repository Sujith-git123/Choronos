import { NavLink, Outlet } from 'react-router-dom';
import {
  Activity,
  BarChart3,
  Cpu,
  FlaskConical,
  Layers,
  LayoutDashboard,
} from 'lucide-react';
import type { StreamState } from '../hooks/useEventStream';

const NAV_ITEMS = [
  { to: '/', label: 'Dashboard', icon: LayoutDashboard, end: true },
  { to: '/jobs', label: 'Job Explorer', icon: Layers, end: false },
  { to: '/workers', label: 'Workers', icon: Cpu, end: false },
  { to: '/analytics', label: 'Analytics', icon: BarChart3, end: false },
  { to: '/lab', label: 'Fault Lab', icon: FlaskConical, end: false },
];

export function Layout({ streamState }: { streamState: StreamState }) {
  const dotClass =
    streamState === 'LIVE'
      ? 'bg-emerald-400 shadow-[0_0_8px_rgba(52,211,153,0.6)]'
      : streamState === 'CONNECTING'
        ? 'bg-amber-400 animate-pulse'
        : 'bg-rose-500';

  return (
    <div className="flex min-h-screen bg-surface-950 text-slate-100">
      <aside className="flex w-60 shrink-0 flex-col border-r border-slate-800/80 bg-surface-900">
        <div className="flex items-center gap-2.5 border-b border-slate-800/80 px-5 py-4">
          <div className="flex h-8 w-8 items-center justify-center rounded-lg bg-indigo-500/20 text-indigo-400 ring-1 ring-indigo-500/40">
            <Activity className="h-4 w-4" />
          </div>
          <div>
            <div className="text-sm font-semibold tracking-wider text-white">CHRONOS</div>
            <div className="font-mono text-[10px] uppercase tracking-widest text-slate-400">
              Distributed Engine
            </div>
          </div>
        </div>

        <nav className="flex-1 space-y-1 p-3">
          {NAV_ITEMS.map(({ to, label, icon: Icon, end }) => (
            <NavLink
              key={to}
              to={to}
              end={end}
              className={({ isActive }) =>
                `flex items-center gap-3 rounded-lg px-3 py-2 text-sm font-medium transition-colors ${
                  isActive
                    ? 'bg-indigo-500/15 text-indigo-300 ring-1 ring-indigo-500/30'
                    : 'text-slate-400 hover:bg-surface-800 hover:text-slate-200'
                }`
              }
            >
              <Icon className="h-4 w-4" />
              {label}
            </NavLink>
          ))}
        </nav>

        <div className="border-t border-slate-800/80 p-4">
          <div className="flex items-center justify-between rounded-md border border-slate-800 bg-surface-950 px-3 py-2">
            <span className="font-mono text-[11px] uppercase text-slate-400">SSE Stream</span>
            <span className="inline-flex items-center gap-1.5 font-mono text-[11px] font-medium text-slate-200">
              <span className={`h-2 w-2 rounded-full ${dotClass}`} />
              {streamState}
            </span>
          </div>
        </div>
      </aside>

      <main className="min-w-0 flex-1 overflow-auto p-6 lg:p-8">
        <Outlet />
      </main>
    </div>
  );
}
