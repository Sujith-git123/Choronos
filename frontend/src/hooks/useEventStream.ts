import { useEffect, useState } from 'react';
import type { OverviewMetrics } from '../types/chronos';

export type StreamState = 'LIVE' | 'CONNECTING' | 'OFFLINE';

export function useEventStream() {
  const [overview, setOverview] = useState<OverviewMetrics | null>(null);
  const [streamState, setStreamState] = useState<StreamState>('CONNECTING');

  useEffect(() => {
    const base = import.meta.env.VITE_API_BASE_URL || '/api/v1';
    const source = new EventSource(`${base}/events/stream`);

    source.onopen = () => setStreamState('LIVE');

    source.addEventListener('metrics.snapshot', (event) => {
      try {
        const parsed = JSON.parse((event as MessageEvent).data) as OverviewMetrics;
        setOverview(parsed);
        setStreamState('LIVE');
      } catch {
        // Ignore malformed SSE frame safely
      }
    });

    source.onerror = () => {
      setStreamState(source.readyState === EventSource.CLOSED ? 'OFFLINE' : 'CONNECTING');
    };

    return () => {
      source.close();
    };
  }, []);

  return { overview, streamState };
}
