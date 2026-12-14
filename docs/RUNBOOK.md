# RUNBOOK (one page) — only tools inside the environment

`C="docker compose --project-directory geofence-1.1.0"`. Logs are JSON on stdout: `$C logs --since 10m api1 | grep '"level":"ERROR"'`.
Every request carries `X-Request-Id`; grep it across `console` (nginx), `api1`, `api2` to follow one request.
Metrics (inside the network, not via the LB): `$C exec api1 wget -qO- localhost:8081/actuator/prometheus | grep -E 'ingest_|alerts_|live_clients|hikaricp'`.
Totals: `GET /api/v1/stats`; rejected lines: `GET /api/v1/rejections` (supervisor). SQL: `$C exec db psql -U geofence -d geofence`.

**Slow ingest.** 1) Rate: `ingest_lines_total` per outcome over time; `ingest_batch_seconds` p95. 2) Retries: `ingest_tx_retries_total` rising → lock conflicts/deadlocks (many parallel batches on the same assets); fewer replay connections or bigger batches help. 3) Pool: `hikaricp_connections_pending` > 0 → DB is the bottleneck. 4) In psql: `SELECT pid, wait_event_type, wait_event, state, now()-xact_start, left(query,80) FROM pg_stat_activity WHERE datname='geofence';` — `Lock` waits on `asset_position` = position contention; `IO` = disk. 5) Is a backfill running? `$C ps`, stop it with `$C stop backfill` (resumable). 6) `docker stats` for CPU/memory saturation (2 cores: DB and 2 JVMs share them).

**Console stops updating.** 1) Badge says "interrupted"? It reconnects by itself with backoff and re-reads the snapshot. 2) `curl`-free check: `$C exec console wget -qO- http://api1:8080/health` and `api2`. 3) `live_clients` gauge on each instance; `$C logs api1 | grep "Live poll failed"` (poller cannot reach DB). 4) nginx: `$C logs console | grep '/api/v1/live'` — status 401 = token expired (sign in again); 502 = both instances down. 5) Data arriving at all? `/api/v1/stats` received count increasing.

**A claim that hangs.** A claim waits on the alert row lock. In psql: `SELECT a.pid, now()-a.xact_start AS age, a.state, left(a.query,80), pg_blocking_pids(a.pid) FROM pg_stat_activity a WHERE cardinality(pg_blocking_pids(a.pid))>0;` Find the blocker (usually `idle in transaction`) and end it: `SELECT pg_terminate_backend(<pid>);`. The waiting claim then completes (or the client gets a clear 409). Repeat claims by the same user are safe (200, no change).
