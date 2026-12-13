import { api } from './api';
import type { Alert, AssetPosition, LiveAlert, LiveRow } from './types';

/**
 * State design:
 *  - Asset positions (3,000 objects, ~1,500 changes/s at 5x) live OUTSIDE React in a Map. The map layer
 *    reads them on a timer; React never re-renders per position.
 *  - Alerts (few, user-facing) are exposed to React through a version counter (useSyncExternalStore).
 *  - Connection state is small React-visible state.
 * Merge rules make every update idempotent: a position only replaces an older observedAt; an alert
 * only replaces a lower version. So duplicate or overlapping updates from either instance are harmless.
 */
export interface Pos { id: string; lat: number; lon: number; h: number | null; t: number; kind: string | null }

export const assets = new Map<string, Pos>();
export const alerts = new Map<string, Alert & { version: number }>();
export let assetsDirty = true;
export function clearAssetsDirty(): void { assetsDirty = false; }

type Conn = { state: 'connecting' | 'live' | 'interrupted'; since: number; lastEvent: number };
export let conn: Conn = { state: 'connecting', since: Date.now(), lastEvent: 0 };

const listeners = new Set<() => void>();
let version = 0;
export function subscribe(f: () => void): () => void { listeners.add(f); return () => listeners.delete(f); }
export function getVersion(): number { return version; }
function emit(): void { version++; listeners.forEach((f) => f()); }

const newAlertListeners = new Set<(a: Alert[]) => void>();
export function onNewAlerts(f: (a: Alert[]) => void): () => void { newAlertListeners.add(f); return () => newAlertListeners.delete(f); }

function setConn(state: Conn['state']): void {
  if (conn.state !== state) { conn = { ...conn, state, since: Date.now() }; emit(); }
}

function mergePos(p: Pos): void {
  const cur = assets.get(p.id);
  if (!cur || p.t >= cur.t) { assets.set(p.id, p); assetsDirty = true; }
}

function mergeAlert(a: Alert, v: number, announce: Alert[]): void {
  const cur = alerts.get(a.alertId);
  if (!cur && a.status === 'OPEN') announce.push(a);
  if (!cur || v >= cur.version) alerts.set(a.alertId, { ...a, version: v });
}

export async function loadSnapshot(): Promise<void> {
  const res = await api<{ items: AssetPosition[]; truncated: boolean }>('/api/v1/assets?bbox=-180,-90,180,90&limit=5000');
  for (const a of res.items) {
    mergePos({ id: a.assetId, lat: a.lat, lon: a.lon, h: a.headingDeg ?? null, t: Date.parse(a.observedAt), kind: a.kind ?? null });
  }
  // Alerts: every OPEN and CLAIMED one, paged with the cursor until done (bounded by the API).
  for (const status of ['OPEN', 'CLAIMED'] as const) {
    let cursor: string | null = null;
    do {
      const q: string = `/api/v1/alerts?status=${status}&limit=500${cursor ? `&cursor=${encodeURIComponent(cursor)}` : ''}`;
      const page: { items: Alert[]; nextCursor: string | null } = await api(q);
      // Snapshot alerts carry no version; give them 0 so any live update wins.
      for (const a of page.items) { const cur = alerts.get(a.alertId); if (!cur) alerts.set(a.alertId, { ...a, version: 0 }); else if (cur.status !== a.status && cur.version === 0) alerts.set(a.alertId, { ...a, version: 0 }); }
      cursor = page.nextCursor;
    } while (cursor);
  }
  emit();
}

export function applyAlert(a: Alert): void {
  const cur = alerts.get(a.alertId);
  alerts.set(a.alertId, { ...a, version: cur?.version ?? 0 });
  emit();
}

/** SSE over fetch (token in a header, not the URL). Reconnects with backoff and re-reads the
 *  snapshot after every (re)connect, so a 30 s outage heals without a page reload. */
export function startLive(token: string): () => void {
  let stopped = false;
  let ctrl: AbortController | null = null;
  let attempt = 0;
  const watchdog = setInterval(() => {
    if (conn.state === 'live' && Date.now() - conn.lastEvent > 25_000) { ctrl?.abort(); }
  }, 5_000);
  const resync = setInterval(() => { if (conn.state === 'live') void loadSnapshot().catch(() => {}); }, 30_000);

  async function run(): Promise<void> {
    while (!stopped) {
      ctrl = new AbortController();
      setConn(attempt === 0 && conn.state === 'connecting' ? 'connecting' : 'interrupted');
      try {
        const res = await fetch('/api/v1/live', { headers: { Authorization: `Bearer ${token}`, Accept: 'text/event-stream' }, signal: ctrl.signal });
        if (!res.ok || !res.body) throw new Error(`live ${res.status}`);
        await loadSnapshot();
        attempt = 0;
        conn = { ...conn, lastEvent: Date.now() };
        setConn('live');
        const reader = res.body.pipeThrough(new TextDecoderStream()).getReader();
        let buf = '';
        for (;;) {
          const { value, done } = await reader.read();
          if (done) break;
          buf += value;
          let idx: number;
          while ((idx = buf.indexOf('\n\n')) >= 0) {
            handle(buf.slice(0, idx));
            buf = buf.slice(idx + 2);
          }
        }
      } catch { /* network loss, abort or server restart: fall through to reconnect */ }
      if (stopped) return;
      setConn('interrupted');
      attempt++;
      await new Promise((r) => setTimeout(r, Math.min(10_000, 500 * 2 ** Math.min(attempt, 5))));
    }
  }

  function handle(block: string): void {
    let event = 'message';
    const data: string[] = [];
    for (const line of block.split('\n')) {
      if (line.startsWith('event:')) event = line.slice(6).trim();
      else if (line.startsWith('data:')) data.push(line.slice(5).replace(/^ /, ''));
    }
    conn = { ...conn, lastEvent: Date.now() };
    if (event === 'positions') {
      for (const r of JSON.parse(data.join('\n')) as LiveRow[]) mergePos({ id: r[0], lat: r[1], lon: r[2], h: r[3], t: r[4], kind: r[5] });
    } else if (event === 'alerts') {
      const announce: Alert[] = [];
      for (const a of JSON.parse(data.join('\n')) as LiveAlert[]) mergeAlert(a, a.version, announce);
      emit();
      if (announce.length) newAlertListeners.forEach((f) => f(announce));
    } else if (event === 'resync') {
      void loadSnapshot().catch(() => {});
    }
  }

  void run();
  return () => { stopped = true; ctrl?.abort(); clearInterval(watchdog); clearInterval(resync); };
}
