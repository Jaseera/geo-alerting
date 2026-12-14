import { useCallback, useEffect, useMemo, useRef, useState, useSyncExternalStore } from 'react';
import { api, ApiError, getToken, setToken, setUnauthorizedHandler } from './api';
import { MapView } from './MapView';
import { alerts, applyAlert, conn, getVersion, onNewAlerts, startLive, subscribe } from './store';
import type { Alert, AssetPosition, LoginResponse, Occupancy, TrackPoint, ZoneDto } from './types';
import { perf } from './perf';

type User = { username: string; role: string };

/** Small inline icons (no icon font or sprite is fetched). Decorative: always aria-hidden. */
const ICONS = {
  bell: 'M10 2.5a5 5 0 0 0-5 5v2.8l-1.4 2.6a.7.7 0 0 0 .6 1.1h11.6a.7.7 0 0 0 .6-1.1L15 10.3V7.5a5 5 0 0 0-5-5Zm-2 13a2 2 0 0 0 4 0',
  bellOff: 'M3 3l14 14M6.2 4.6A5 5 0 0 1 15 7.5v2.8l.9 1.7M13.5 14H4.2a.7.7 0 0 1-.6-1.1L5 10.3V7.5M8 15.5a2 2 0 0 0 4 0',
  logout: 'M8 3.5H5a1.5 1.5 0 0 0-1.5 1.5v10A1.5 1.5 0 0 0 5 16.5h3M12.5 13.5 16 10l-3.5-3.5M16 10H8',
  pin: 'M10 17.5s5.5-5 5.5-9.5a5.5 5.5 0 0 0-11 0c0 4.5 5.5 9.5 5.5 9.5Zm0-7.5a2 2 0 1 0 0-4 2 2 0 0 0 0 4Z',
  user: 'M10 10a3.2 3.2 0 1 0 0-6.4A3.2 3.2 0 0 0 10 10Zm-6 6.5c.6-3 3.1-4.5 6-4.5s5.4 1.5 6 4.5',
  clock: 'M10 17a7 7 0 1 0 0-14 7 7 0 0 0 0 14Zm0-10.5V10l2.5 1.5',
  shield: 'M10 2.5 4 5v4.5c0 3.8 2.6 6.7 6 8 3.4-1.3 6-4.2 6-8V5l-6-2.5Z',
  layers: 'M10 3 2.5 7 10 11l7.5-4L10 3Zm-7.5 7L10 14l7.5-4M2.5 13 10 17l7.5-4',
  check: 'M4 10.5 8 14.5 16 6',
} as const;
function Icon({ name, size = 16 }: { name: keyof typeof ICONS; size?: number }): JSX.Element {
  return (
    <svg className="icon" viewBox="0 0 20 20" width={size} height={size} aria-hidden="true" focusable="false">
      <path d={ICONS[name]} fill="none" stroke="currentColor" strokeWidth="1.6" strokeLinecap="round" strokeLinejoin="round" />
    </svg>
  );
}

export function App(): JSX.Element {
  const [user, setUser] = useState<User | null>(() => { const u = sessionStorage.getItem('user'); return u && getToken() ? (JSON.parse(u) as User) : null; });
  const logout = useCallback(() => { setToken(null); sessionStorage.removeItem('user'); setUser(null); }, []);
  useEffect(() => setUnauthorizedHandler(logout), [logout]);
  if (!user) return <Login onLogin={(u) => { sessionStorage.setItem('user', JSON.stringify(u)); setUser(u); }} />;
  return <Console user={user} onLogout={logout} />;
}

function Login({ onLogin }: { onLogin: (u: User) => void }): JSX.Element {
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  async function submit(e: React.FormEvent<HTMLFormElement>): Promise<void> {
    e.preventDefault(); setBusy(true); setError(null);
    const f = new FormData(e.currentTarget);
    try {
      const r = await api<LoginResponse>('/api/v1/auth/login', { method: 'POST', body: JSON.stringify({ username: f.get('username'), password: f.get('password') }) });
      if (r.user.role === 'INGEST') { setError('The feed account cannot use the console.'); return; }
      setToken(r.accessToken); onLogin(r.user);
    } catch { setError('Sign-in failed: check the username and password.'); } finally { setBusy(false); }
  }
  return (
    <div className="login-page">
      <aside className="login-hero" aria-hidden="true">
        <div className="login-hero-brand"><span className="brand-mark" /><span>Zone console</span></div>
        <div className="login-hero-copy">
          <p className="login-hero-title">Asset tracking and geofence monitoring</p>
          <ul>
            <li><Icon name="pin" />Live positions for every tracked asset</li>
            <li><Icon name="shield" />Instant alerts on restricted-zone entry</li>
            <li><Icon name="check" />Claim, hand over and resolve with a full audit trail</li>
          </ul>
        </div>
        <div className="login-hero-foot">Operations console</div>
      </aside>
      <main className="login">
        <div className="login-card">
          <div className="login-brand"><span className="brand-mark" aria-hidden="true" /><h1>Zone console</h1></div>
          <p className="login-sub">Sign in to monitor live positions and restricted-zone alerts.</p>
          <form onSubmit={submit} aria-describedby={error ? 'login-err' : undefined}>
            <label htmlFor="u">Username</label><input id="u" name="username" autoComplete="username" required />
            <label htmlFor="p">Password</label><input id="p" name="password" type="password" autoComplete="current-password" required />
            {error && <p id="login-err" role="alert" className="error">{error}</p>}
            <button type="submit" className="primary" disabled={busy}>{busy ? 'Signing in…' : 'Sign in'}</button>
          </form>
        </div>
      </main>
    </div>
  );
}

function Console({ user, onLogout }: { user: User; onLogout: () => void }): JSX.Element {
  useSyncExternalStore(subscribe, getVersion);
  const [zones, setZones] = useState<ZoneDto[]>([]);
  const [selected, setSelected] = useState<string | null>(null);
  const [tab, setTab] = useState<'alerts' | 'occupancy'>('alerts');
  const [announcement, setAnnouncement] = useState('');

  useEffect(() => startLive(getToken()!), []);
  let activeAlerts = 0; for (const a of alerts.values()) if (a.status !== 'RESOLVED') activeAlerts++;
  useEffect(() => { void api<{ items: ZoneDto[] }>('/api/v1/zones').then((r) => setZones(r.items)); }, []);

  // New-alert announcements, batched: at most one message every 5 s so a screen reader is not flooded.
  const pending = useRef<Alert[]>([]);
  const [muted, setMuted] = useState(false);
  useEffect(() => onNewAlerts((a) => { pending.current.push(...a); }), []);
  useEffect(() => {
    const t = setInterval(() => {
      const p = pending.current; pending.current = [];
      if (p.length === 0 || muted) return;
      setAnnouncement(p.length === 1 ? `New alert: ${p[0]!.assetId} entered ${zoneName(zones, p[0]!.zoneId)}.` : `${p.length} new alerts, first ${p[0]!.assetId} in ${zoneName(zones, p[0]!.zoneId)}.`);
    }, 5000);
    return () => clearInterval(t);
  }, [muted, zones]);

  return (
    <div className="app">
      <a href="#alerts-panel" className="skip">Skip to alerts</a>
      <header>
        <div className="brand"><span className="brand-mark" aria-hidden="true" /><h1>Zone console</h1></div>
        <ConnectionBadge />
        <span className="header-sep" aria-hidden="true" />
        <span className="user-chip">
          <span className="avatar" aria-hidden="true">{user.username.slice(0, 2).toUpperCase()}</span>
          <span className="who"><span className="sr-only">Signed in as </span><strong>{user.username}</strong><span className="role">{user.role}</span></span>
        </span>
        <button className="ghost" onClick={() => setMuted((m) => !m)} aria-pressed={muted}><Icon name={muted ? 'bellOff' : 'bell'} />{muted ? 'Announcements off' : 'Announcements on'}</button>
        <button className="ghost" onClick={onLogout}><Icon name="logout" />Sign out</button>
      </header>
      <div className="live-region" aria-live="polite" role="status">{announcement}</div>
      <main className="layout">
        <MapView zones={zones} selected={selected} track={useTrack(selected)} onSelect={setSelected} />
        <aside className="side">
          {selected && <AssetDetail assetId={selected} onClose={() => setSelected(null)} />}
          <div role="tablist" aria-label="Side panel">
            <button role="tab" aria-selected={tab === 'alerts'} aria-controls="alerts-panel" onClick={() => setTab('alerts')}><Icon name="shield" />Alerts<span className="tab-count">{activeAlerts}</span></button>
            <button role="tab" aria-selected={tab === 'occupancy'} aria-controls="occ-panel" onClick={() => setTab('occupancy')}><Icon name="layers" />Zone occupancy</button>
          </div>
          {tab === 'alerts' ? <AlertPanel user={user} zones={zones} onSelectAsset={setSelected} /> : <OccupancyPanel onSelectAsset={setSelected} />}
        </aside>
      </main>
      <footer>Longest main-thread task: {Math.round(perf.maxLongTaskMs)} ms · tasks over 200 ms: {perf.over200}</footer>
    </div>
  );
}

const zoneName = (zones: ZoneDto[], id: string): string => zones.find((z) => z.zoneId === id)?.name ?? id;

function ConnectionBadge(): JSX.Element {
  useSyncExternalStore(subscribe, getVersion);
  const [, tick] = useState(0);
  useEffect(() => { const t = setInterval(() => tick((x) => x + 1), 1000); return () => clearInterval(t); }, []);
  const label = conn.state === 'live' ? 'Live' : conn.state === 'connecting' ? 'Connecting…'
    : `Live updates interrupted for ${Math.round((Date.now() - conn.since) / 1000)} s — reconnecting`;
  return <span className={`badge ${conn.state}`} role="status">{label}</span>;
}

function useTrack(assetId: string | null): TrackPoint[] {
  const [track, setTrack] = useState<TrackPoint[]>([]);
  useEffect(() => {
    if (!assetId) { setTrack([]); return; }
    let live = true;
    const load = (): void => {
      void api<AssetPosition>(`/api/v1/assets/${encodeURIComponent(assetId)}`).then((p) => {
        const from = new Date(Date.parse(p.observedAt) - 10 * 60_000).toISOString();
        return api<{ items: TrackPoint[] }>(`/api/v1/assets/${encodeURIComponent(assetId)}/track?from=${from}&limit=1000`);
      }).then((r) => { if (live) setTrack(r.items); }).catch(() => {});
    };
    load(); const t = setInterval(load, 5000);
    return () => { live = false; clearInterval(t); };
  }, [assetId]);
  return track;
}

function AssetDetail({ assetId, onClose }: { assetId: string; onClose: () => void }): JSX.Element {
  const [pos, setPos] = useState<AssetPosition | null>(null);
  const track = useTrack(assetId);
  useEffect(() => {
    let live = true;
    const load = (): void => { void api<AssetPosition>(`/api/v1/assets/${encodeURIComponent(assetId)}`).then((p) => live && setPos(p)).catch(() => {}); };
    load(); const t = setInterval(load, 2000);
    return () => { live = false; clearInterval(t); };
  }, [assetId]);
  return (
    <section className="detail" aria-labelledby="detail-h">
      <div className="detail-head">
        <span className={`detail-icon ${pos?.kind === 'AIR' ? 'air' : 'surface'}`} aria-hidden="true"><Icon name="pin" size={18} /></span>
        <div><div className="detail-kicker">Selected asset</div><h2 id="detail-h">Asset {assetId}</h2></div>
      </div>
      <button className="close" onClick={onClose} aria-label="Close asset detail">×</button>
      {pos ? (
        <dl>
          <dt>Observed</dt><dd>{pos.observedAt}</dd>
          <dt>Position</dt><dd>{pos.lat.toFixed(5)}, {pos.lon.toFixed(5)}</dd>
          <dt>Kind</dt><dd>{pos.kind ?? '—'}</dd>
          <dt>Speed / heading</dt><dd>{pos.speedKn ?? '—'} kn / {pos.headingDeg ?? '—'}°</dd>
          <dt>Source</dt><dd>{pos.source ?? '—'}</dd>
          <dt>Source type</dt><dd>{track.find((t) => t.reportId === pos.reportId)?.sourceType ?? track[track.length - 1]?.sourceType ?? '—'}</dd>
          <dt>Report</dt><dd>{pos.reportId}</dd>
          <dt>Recent track</dt><dd>{track.length} points in the last 10 minutes</dd>
        </dl>
      ) : <p>Loading…</p>}
    </section>
  );
}

/** Who is inside which zone right now, from the server (same geometry that raises alerts, so the
 *  console never disagrees with the backend). Refreshed every 5 s; null until the first answer. */
function useOccupancy(): Occupancy[] | null {
  const [rows, setRows] = useState<Occupancy[] | null>(null);
  useEffect(() => {
    let live = true;
    const load = (): void => { void api<{ items: Occupancy[] }>('/api/v1/zones/occupancy').then((r) => { if (live) setRows(r.items); }).catch(() => {}); };
    load(); const t = setInterval(load, 5000);
    return () => { live = false; clearInterval(t); };
  }, []);
  return rows;
}

/** Display only: an alert records an ENTRY and is never changed by later movement (brief, alert rule).
 *  This tells the operator whether the asset is still in the zone, to help triage before resolving. */
function PresenceTag({ inside }: { inside: boolean | null }): JSX.Element {
  if (inside === null) return <span className="presence unknown">Checking position…</span>;
  return inside
    ? <span className="presence inside"><span aria-hidden="true">● </span>Still inside the zone</span>
    : <span className="presence left"><span aria-hidden="true">○ </span>Has left the zone</span>;
}

function AlertPanel({ user, zones, onSelectAsset }: { user: User; zones: ZoneDto[]; onSelectAsset: (id: string) => void }): JSX.Element {
  useSyncExternalStore(subscribe, getVersion);
  const occupancy = useOccupancy();
  const insideByZone = useMemo(
    () => (occupancy ? new Map(occupancy.map((z) => [z.zoneId, new Set(z.assetIds)])) : null),
    [occupancy],
  );
  const isInside = (a: Alert): boolean | null => (insideByZone ? insideByZone.get(a.zoneId)?.has(a.assetId) ?? false : null);
  const [messages, setMessages] = useState<Record<string, string>>({});
  const [resolving, setResolving] = useState<Alert | null>(null);
  const [filter, setFilter] = useState<'active' | 'mine'>('active');
  let open = 0; let claimed = 0; let mineCount = 0;
  for (const a of alerts.values()) {
    if (a.status === 'OPEN') open++;
    else if (a.status === 'CLAIMED') { claimed++; if (a.claimedBy === user.username) mineCount++; }
  }
  const list = [...alerts.values()]
    .filter((a) => a.status !== 'RESOLVED' && (filter === 'active' || a.claimedBy === user.username))
    .sort((a, b) => Number(a.alertId) - Number(b.alertId));

  async function command(a: Alert, cmd: 'claim' | 'release', ): Promise<void> {
    setMessages((m) => ({ ...m, [a.alertId]: '' }));
    try {
      applyAlert(await api<Alert>(`/api/v1/alerts/${a.alertId}/${cmd}`, { method: 'POST' }));
      setMessages((m) => ({ ...m, [a.alertId]: cmd === 'claim' ? 'You own this alert.' : 'Released.' }));
    } catch (e) { setMessages((m) => ({ ...m, [a.alertId]: explain(e) })); void refresh(a.alertId); }
  }
  async function refresh(id: string): Promise<void> { try { applyAlert(await api<Alert>(`/api/v1/alerts/${id}`)); } catch { /* ignore */ } }

  return (
    <section id="alerts-panel" role="tabpanel" aria-labelledby="alerts-h" tabIndex={-1}>
      <div className="summary" aria-label="Alert summary">
        <div className="tile open"><span className="tile-value">{open}</span><span className="tile-label">Open</span></div>
        <div className="tile claimed"><span className="tile-value">{claimed}</span><span className="tile-label">Claimed</span></div>
        <div className="tile mine"><span className="tile-value">{mineCount}</span><span className="tile-label">Mine</span></div>
      </div>
      <div className="panel-head">
      <h2 id="alerts-h">Alerts ({list.length})</h2>
      <fieldset className="filter"><legend className="sr-only">Show</legend>
        <label><input type="radio" name="f" checked={filter === 'active'} onChange={() => setFilter('active')} /> All open and claimed</label>
        <label><input type="radio" name="f" checked={filter === 'mine'} onChange={() => setFilter('mine')} /> Mine</label>
      </fieldset>
      </div>
      <ul className="alerts">
        {list.map((a) => {
          const mine = a.claimedBy === user.username; const sup = user.role === 'SUPERVISOR';
          const label = `alert ${a.alertId}, ${a.assetId} in ${zoneName(zones, a.zoneId)}`;
          return (
            <li key={a.alertId} className={`alert ${a.status.toLowerCase()}`}>
              <div className="alert-top">
                <strong className={`status ${a.status.toLowerCase()}`}>{a.status}</strong>
                <span className="alert-id">#{a.alertId}</span>
                <span className="alert-time"><Icon name="clock" size={13} />Opened {a.openedAt.slice(11, 19)} UTC</span>
              </div>
              <div className="alert-title"><button className="link asset-link" onClick={() => onSelectAsset(a.assetId)} aria-label={`Show ${a.assetId} on map`}>{a.assetId}</button> in <span className="zone-ref">{a.zoneId}</span> {zoneName(zones, a.zoneId)}</div>
              <div className="alert-foot">
              <div className="alert-facts">
                <PresenceTag inside={isInside(a)} />
                <span className={`owner${a.claimedBy ? ' set' : ''}`}><Icon name="user" size={13} />owner: {a.claimedBy ?? 'none'}</span>
              </div>
              <div className="actions">
                {a.status === 'OPEN' && <button onClick={() => void command(a, 'claim')} className="primary" aria-label={`Claim ${label}`}>Claim</button>}
                {a.status === 'CLAIMED' && (mine || sup) && <button onClick={() => void command(a, 'release')} aria-label={`Release ${label}`}>Release</button>}
                {a.status === 'CLAIMED' && (mine || sup) && <button onClick={() => setResolving(a)} aria-label={`Resolve ${label}`}>Resolve…</button>}
              </div>
              </div>
              {messages[a.alertId] && <p className="msg" role="status">{messages[a.alertId]}</p>}
            </li>
          );
        })}
      </ul>
      {resolving && <ResolveDialog alert={resolving} onClose={(msg) => { if (msg) setMessages((m) => ({ ...m, [resolving.alertId]: msg })); setResolving(null); }} />}
    </section>
  );
}

/** A lost race is an expected outcome, explained in words, never a generic error. */
function explain(e: unknown): string {
  if (e instanceof ApiError) {
    switch (e.code) {
      case 'ALERT_ALREADY_CLAIMED': return `Someone else claimed this alert first. ${e.problem?.detail ?? ''}`;
      case 'NOT_ALERT_OWNER': return `You no longer own this alert. ${e.problem?.detail ?? ''}`;
      case 'INVALID_STATE': return `The alert changed meanwhile: ${e.problem?.detail ?? 'refresh'}.`;
      case 'VALIDATION_FAILED': return e.problem?.detail ?? 'Check the input.';
    }
  }
  return 'The request failed (network?). Try again.';
}

function ResolveDialog({ alert, onClose }: { alert: Alert; onClose: (msg?: string) => void }): JSX.Element {
  const ref = useRef<HTMLDialogElement>(null);
  const [note, setNote] = useState('');
  const [error, setError] = useState<string | null>(null);
  useEffect(() => { ref.current?.showModal(); }, []);
  async function submit(e: React.FormEvent): Promise<void> {
    e.preventDefault();
    if (!note.trim()) { setError('A note is required.'); return; }
    try { applyAlert(await api<Alert>(`/api/v1/alerts/${alert.alertId}/resolve`, { method: 'POST', body: JSON.stringify({ note }) })); onClose('Resolved.'); }
    catch (err) { setError(explain(err)); }
  }
  return (
    <dialog ref={ref} onCancel={() => onClose()} aria-labelledby="rd-h">
      <form onSubmit={submit}>
        <h2 id="rd-h">Resolve alert #{alert.alertId} ({alert.assetId})</h2>
        <label htmlFor="note">Resolution note (1–500 characters)</label>
        <textarea id="note" value={note} maxLength={500} required onChange={(e) => setNote(e.target.value)} aria-describedby="note-count note-err" rows={4} />
        <div id="note-count" className="meta">{note.length}/500</div>
        {error && <p id="note-err" role="alert" className="error">{error}</p>}
        <div className="actions"><button type="submit" className="primary">Resolve</button><button type="button" onClick={() => onClose()}>Cancel</button></div>
      </form>
    </dialog>
  );
}

function OccupancyPanel({ onSelectAsset }: { onSelectAsset: (id: string) => void }): JSX.Element {
  const rows = useOccupancy() ?? [];
  return (
    <section id="occ-panel" role="tabpanel" aria-labelledby="occ-h">
      <h2 id="occ-h">Assets inside each zone</h2>
      <table>
        <caption className="sr-only">Zones with the assets currently inside them; refreshed every 5 seconds</caption>
        <thead><tr><th scope="col">Zone</th><th scope="col">Class</th><th scope="col">Assets inside</th></tr></thead>
        <tbody>
          {rows.map((z) => (
            <tr key={z.zoneId}>
              <th scope="row"><span className="zone-ref">{z.zoneId}</span> {z.name} <span className="occ-count" aria-hidden="true">{z.assetIds.length}</span></th><td><span className={`cls ${z.zoneClass.toLowerCase()}`}>{z.zoneClass}</span></td>
              <td>{z.assetIds.length === 0 ? <span className="none">none</span> : <div className="chips">{z.assetIds.slice(0, 50).map((id) => <button key={id} className="link chip" onClick={() => onSelectAsset(id)}>{id}</button>)}{z.assetIds.length > 50 && <span className="more">{` and ${z.assetIds.length - 50} more`}</span>}</div>}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </section>
  );
}
