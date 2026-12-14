# CR-1 change record: report.source_type (v1.1.0)

**Change.** Every report gets `source_type` (SAT→SATELLITE, GND→GROUND, MOB→MOBILE, else/none→UNKNOWN), mandatory,
returned on track points as `sourceType`, filterable with `?sourceType=`. Pattern: expand → migrate code → backfill → contract.
Assumed: 500 M rows, continuous writes, v1.0.0 and v1.1.0 running side by side during steps 2–3.

| # | Step (command in INSTALL.md c) | Locks and duration | Verify | Roll back |
|---|---|---|---|---|
| 1 | **Expand** (V3): add nullable `source_type` (no default → metadata only), SQL function `report_source_type`, BEFORE INSERT trigger that fills NULLs, `backfill_progress` table | ACCESS EXCLUSIVE on `report` for milliseconds (measured 50 ms with live writes); `lock_timeout=3s` so it fails fast instead of queueing writers behind it; retry if it times out | `\d report` shows column + trigger; new rows from **v1.0.0** have `source_type` set (measured: 0 NULLs) | `rollback/undo-V3.sql` (metadata only, ms). v1.0.0 ignores the column, so leaving it is also safe |
| 2 | **Roll the app**: api1 → 1.1.0 (`--wait` healthy), then api2, then console. 1.1.0 writes `source_type` itself and reads `coalesce(source_type, report_source_type(source))`, so it is correct before the backfill | No DB locks. Graceful shutdown drains in-flight requests; nginx retries a refused connection on the other instance (`proxy_next_upstream … non_idempotent`; ingest is idempotent) | `/health` 200 on both; replay shows 0 HTTP errors; track returns `sourceType` | `API1_VERSION=1.0.0 docker compose … up -d --no-deps --wait api1` (same for api2). Schema stays compatible |
| 3 | **Backfill** old rows (`APP_MODE=backfill`): keyset over the PK, 5,000 rows per transaction, `UPDATE … WHERE source_type IS NULL` | Row locks on ≤5,000 rows for a few ms per chunk; never a table lock; `lock_timeout 2s`, `statement_timeout 30s` | Log shows rowsDone/rowsPerSec; `SELECT * FROM backfill_progress` (finished = true) | Nothing to undo (values are derived). Stop any time (`docker compose stop`/Ctrl-C); re-run resumes from `last_key` |
| 4 | **Contract** (V4–V6): `CHECK (source_type IS NOT NULL) NOT VALID` → `VALIDATE CONSTRAINT` → `SET NOT NULL` → drop CHECK | V4/V6: ACCESS EXCLUSIVE, milliseconds (V6 skips the scan because a valid CHECK proves no NULLs, PG ≥12). V5 scans but holds SHARE UPDATE EXCLUSIVE: reads and writes continue | `\d report`: `not null`; V5 failing = a NULL remains (nothing changed; re-run step 3) | `rollback/undo-V6.sql` (DROP NOT NULL, ms) |

**Before the final step must be true:** backfill finished (`backfill_progress.finished`), the trigger exists (so no writer,
old or new, can insert NULL), and every instance healthy. The VALIDATE in V5 is itself the proof: it fails if one NULL is left.

**Backfill duration at 500 M rows.** Measured on a laptop PostgreSQL 16: 2 M rows unthrottled in 24.9 s = **~80,000 rows/s**
with concurrent inserts running. 500 M / 80 k ≈ 1.7 h flat out. In production it runs **throttled to 20,000 rows/s ≈ 7 h**
(`BACKFILL_MAX_ROWS_PER_SEC`), longer on slow disks; plan a quiet period, it is resumable.

**Keeping the backfill off live traffic's back.** Small chunks in their own short transactions (no long-held locks, no long
snapshot holding back vacuum); rate cap; pauses 0.5 s whenever more than `BACKFILL_MAX_ACTIVE` other sessions are active;
`lock_timeout`/`statement_timeout` so it yields rather than blocks; runs as a separate one-shot container that can be stopped
instantly. Watch for: WAL volume (~1 full row image per updated row → check disk and replica lag) and table bloat — the
updates are mostly non-HOT, so run `VACUUM (ANALYZE) report` afterwards or let autovacuum catch up between chunks.
No index is added for the filter: track reads are already by `(asset_id, observed_at)`; an index on 500 M rows would be
`CREATE INDEX CONCURRENTLY` in its own non-transactional migration.
