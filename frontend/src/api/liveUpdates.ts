/**
 * The live feed of incident changes (D44, teacher's rule 2: React in sync with ServiceNow).
 *
 * The Incident service watches ServiceNow and tells every open screen "this incident changed", whether it was changed here, by a
 * colleague, or in the ServiceNow portal. This hook keeps one connection open (GET /api/incidents/stream, with the login token),
 * and when an event arrives it makes the lists, the open incident and the dashboard read their data again.
 * If the connection drops it connects again, waiting longer each time (1, 2, 4 ... at most 15 seconds).
 */
import { useCallback, useEffect, useRef, useState } from 'react';
import { useQueryClient } from '@tanstack/react-query';
import { API_BASE_URL } from './config';
import { session } from './session';
import { parseSse } from './sse';

export interface LiveChange {
  id: number;
  number: string;
  state: string;
  at: string;
}

const MAX_WAIT_MS = 15_000;
/** The same change can arrive twice (announced at once by ICC and found again by the watch): show it once. */
const SAME_CHANGE_MS = 10_000;

export function useLiveIncidentUpdates(): { change: LiveChange | null; dismiss: () => void } {
  const queryClient = useQueryClient();
  const [change, setChange] = useState<LiveChange | null>(null);
  const lastShown = useRef<{ key: string; at: number } | null>(null);

  useEffect(() => {
    let stop = new AbortController();
    // the pause before the next try: it grows while the connection fails, and goes back to one second once it works
    const backoff = { ms: 1000 };
    let readyBefore = false;

    async function connect(signal: AbortSignal): Promise<boolean> {
      const token = session.getToken();
      if (!token) return false;
      const response = await fetch(`${API_BASE_URL}/api/incidents/stream`, {
        headers: { Authorization: `Bearer ${token}`, Accept: 'text/event-stream' },
        signal,
      });
      if (response.status === 401) {
        session.notifyUnauthorized();
        return false;
      }
      if (!response.ok || !response.body) return true;   // try again later

      const reader = response.body.getReader();
      const decoder = new TextDecoder();
      let pending = '';
      for (;;) {
        const { value, done } = await reader.read();
        if (done) return true;
        const parsed = parseSse(pending + decoder.decode(value, { stream: true }));
        pending = parsed.rest;
        for (const event of parsed.events) {
          if (event.event === 'ready') {
            backoff.ms = 1000;
            // the connection is renewed every minute: whatever changed in the gap is read again
            if (readyBefore) {
              void queryClient.invalidateQueries({ queryKey: ['incidents'] });
              void queryClient.invalidateQueries({ queryKey: ['majorIncidents'] });
            }
            readyBefore = true;
          }
          if (event.event !== 'incident') continue;
          let incident: LiveChange;
          try {
            incident = JSON.parse(event.data) as LiveChange;
          } catch {
            continue;
          }
          void queryClient.invalidateQueries({ queryKey: ['incidents'] });
          // a major incident is an incident in ServiceNow (D48): a change to one may be a change to the other
          void queryClient.invalidateQueries({ queryKey: ['majorIncidents'] });
          void queryClient.invalidateQueries({ queryKey: ['dashboard'] });
          const key = `${incident.id}:${incident.state}`;
          const now = Date.now();
          if (!lastShown.current || lastShown.current.key !== key || now - lastShown.current.at > SAME_CHANGE_MS) {
            lastShown.current = { key, at: now };
            setChange(incident);
          }
        }
      }
    }

    async function run(signal: AbortSignal) {
      while (!signal.aborted) {
        let again = true;
        try {
          again = await connect(signal);
        } catch {
          // no connection (the backend is restarting, or the network is away): wait and try again
        }
        if (!again || signal.aborted) return;
        await new Promise((resolve) => setTimeout(resolve, backoff.ms));
        backoff.ms = Math.min(backoff.ms * 2, MAX_WAIT_MS);
      }
    }

    // A page the user has left may be kept alive by the browser (back/forward cache) with its connection still open. A browser allows only
    // a few connections to one address, so a handful of such pages would block every other request: close on leaving, reopen on return.
    const leave = () => stop.abort();
    const comeBack = (event: PageTransitionEvent) => {
      if (!event.persisted) return;
      stop = new AbortController();
      void run(stop.signal);
    };
    window.addEventListener('pagehide', leave);
    window.addEventListener('pageshow', comeBack);

    void run(stop.signal);
    return () => {
      window.removeEventListener('pagehide', leave);
      window.removeEventListener('pageshow', comeBack);
      stop.abort();
    };
  }, [queryClient]);

  const dismiss = useCallback(() => setChange(null), []);
  return { change, dismiss };
}
