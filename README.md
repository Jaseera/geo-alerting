# Geofence alerting — live positions, restricted-zone alerts, air-gapped delivery

Java 21 / Spring Boot 3.5 / PostgreSQL 16 backend (2 instances), React 18 + TypeScript (strict) + MapLibre console,
nginx load balancer, delivered as an offline Docker bundle. Contract: `api/openapi.yaml` (1.1.0).

## Run
* **Offline (target):** see [INSTALL.md](INSTALL.md). Five commands, port 8080.
* **Online (developer):** `cd backend && mvn verify` (unit + integration tests, needs Docker for Testcontainers; report in
  `backend/target/surefire-reports`; a recorded run is in [docs/evidence/test-report.md](docs/evidence/test-report.md)). `cd console && npm ci && npm run build`. Bundle: `scripts/build-bundle.sh 1.1.0`.
* **Feed:** `FEED_PASSWORD=... python3 tools/replay.py --base-url http://localhost:8080 --speed max`

### Run locally (no Docker, local PostgreSQL 15+)
1. Create the role and database once (as a superuser; the password is passed in, never stored):
   `psql -h localhost -p 5432 -U postgres -v app_password='<choose>' -f backend/db/local-setup.sql`
2. Copy `backend/.env.example` to `backend/.env` (untracked) and set `DB_PASSWORD` to the same value. Put a users file
   at `deploy/secrets/users.json` (for example the pack's `seed-users.sample.json`) or set `APP_USERS_FILE`.
3. API: `cd backend && mvn spring-boot:run "-Dspring-boot.run.profiles=local"`. The `local` profile
   (`application-local.properties`) reads `backend/.env`, applies pending Flyway migrations at start-up (`DB_MIGRATE_ON_START`),
   serves the API on `:8080` and health/metrics on `:8081`. Only the local profile migrates on start-up; the delivered
   system keeps that a separate `APP_MODE=migrate` step.
4. Console: `cd console && npm ci && npm run dev`, then open http://localhost:5173. Vite proxies `/api` and `/health`
   to `VITE_API_TARGET` (default `http://localhost:8080`, see `console/.env.example`).
5. This runs one API instance. The two-instance guarantees are exercised by `mvn verify` and the compose topology.

## Architecture and data flow
```
replay.py ──POST ndjson──▶ nginx :8080 ──▶ api1 ┐                 ┌─ report (track, PK report_id)
browser  ◀──SSE /api/v1/live── nginx ◀── api2 ┘──▶ PostgreSQL ──┼─ asset_position (1 row/asset)
                                                                   ├─ alert (+ trigger → alert_audit)
                                                                   └─ rejected_line, ingest_counter
```
Ingest: parse each line alone (outside the transaction) → one transaction: insert reports `ON CONFLICT DO NOTHING` → lock
touched `asset_position` rows in `asset_id` order → plan (pure `PositionPlanner`) → update positions → insert alerts (partial
unique index) → store rejections → add to sharded counters. Live: each instance polls changed rows (updated_at > watermark − 3 s)
every 0.5 s and fans out over SSE; clients merge idempotently (newest observedAt / highest version wins) and re-read a snapshot
on (re)connect and every 30 s. Zones: loaded at start-up from `zones.geojson`, point-in-polygon in Java.

### Backend layout and configuration
`backend/src/main/java/dev/geofence/`:

| Package | Holds |
|---|---|
| `controller` | REST endpoints: role check, parameter parsing, one service call, entity → DTO. No data access. |
| `service` | Transaction boundaries and business logic (`IngestService`, `AlertService`, pure `PositionPlanner`, `AlertCommands`, `ReportParser`), live stream (`LiveHub`, `LivePoller`). |
| `repository` | All database access. Explicit SQL (`JdbcTemplate`) where a rule depends on it: set-based ingest with `ON CONFLICT` (R1), `FOR UPDATE` row locks (R2, R4), guarded status updates. Spring Data JPA for the read-only lists (`AlertAuditRepository`, `RejectedLineRepository`). |
| `entity` | JPA `@Entity` classes, one per table: `Report`, `AssetPosition`, `Alert`, `AlertAudit`, `RejectedLine`, `IngestCounter`, `AppSecret`, `BackfillProgress`. |
| `dto` | Request/response records that follow `api/openapi.yaml`. |
| `model` | Domain values that are not tables: parsed `PositionReport`, `ParsedLine`, `Zone`, `Polygon`, `ZoneIndex`, enums. |
| `config`, `security`, `web`, `tools` | Configuration and zone loading; bearer tokens; problem+json, request ids; the `migrate`/`backfill` one-shot modes. |

Configuration is `application.properties` (all environments) plus `application-local.properties` (profile `local`).
`spring.jpa.hibernate.ddl-auto=validate`: at start-up Hibernate checks every entity against the Flyway-migrated schema
and refuses to start on a mismatch, but never creates or alters anything. `update`/`create` are deliberately not used:
the house conventions forbid schema changes through the ORM, and R3/R5 depend on a partial unique index and triggers
that Hibernate cannot generate. Writes stay in explicit SQL rather than JPA `save()` because the rules rely on
`INSERT … ON CONFLICT`, `SELECT … FOR UPDATE` and set-based statements (2,000 lines/s target).

## Rule table
| Rule | Mechanism (where it cannot be bypassed) | Test |
|---|---|---|
| R1 exactly-once | `report.report_id` PRIMARY KEY + `INSERT … ON CONFLICT DO NOTHING`; only inserted rows reach the planner; whole batch idempotent so deadlock retries are safe | `RulesIT.r1_redelivery_in_parallel_on_both_instances_changes_nothing` |
| R2 event time | `SELECT … FOR UPDATE` on positions (sorted); planner applies reports in (observedAt, reportId) order; SQL guard `WHERE p.observed_at < new …` so a position can never move backwards | `r2_late_report_is_track_only…`, `r2_out_of_order_parallel_delivery…`, `CoreCheck`/`UnitTest` |
| R3 one active alert | partial unique index `(asset_id, zone_id) WHERE status IN ('OPEN','CLAIMED')` + `ON CONFLICT DO NOTHING` | `r3_one_active_alert…_then_new_after_resolve` |
| R4 one owner | single `claimed_by` column + CHECKs; command does `SELECT … FOR UPDATE`, then pure decision table `AlertCommands` | `r4_parallel_claims_exactly_one_wins`, `UnitTest.commandTable` |
| R5 audit | AFTER INSERT/UPDATE trigger on `alert` writes `alert_audit` (same transaction by construction; illegal transitions raise); UPDATE/DELETE/TRUNCATE on audit refused by trigger | `r5_every_change_is_audited_and_audit_is_append_only` |
| R6 bad input isolated | per-line verdict that cannot throw; NUL / lone surrogates / invalid UTF-8 caught before SQL; rejected lines stored (`rejected_line`, `GET /api/v1/rejections`) and counted | `r6_bad_lines_are_isolated_counted_and_inspectable`, `UnitTest.parser*` |

## Five most important decisions (and the alternatives rejected)
1. **Rules in the database, not in instance memory.** PK, partial unique index, row locks, audit trigger. Rejected: in-JVM locks/caches (don't span two instances), advisory locks (PostgreSQL-only, easy to forget).
2. **Row lock per asset in sorted order + pure planner** instead of SERIALIZABLE (retry storms at 2,000 lines/s) or a single-writer queue/broker (extra component to operate).
3. **Audit by trigger** instead of service code: no code path — including a future one — can change state without an audit row.
4. **Live updates via DB polling with overlap + idempotent client merge** instead of Kafka/Redis pub-sub (new component) or LISTEN/NOTIFY (8 kB payload limit, PostgreSQL-only, lost on reconnect). Cost: ≤0.5 s latency and some re-sent rows.
5. **Schema changes only through a one-shot `migrate` container with explicit targets** instead of Flyway-on-startup: makes the CR-1 expand/contract steps operator-controlled and keeps v1.0.0 restartable after V3.

Also: zones in Java (12 polygons; no PostGIS → portable), stateless HMAC tokens with the key shared via DB, no basemap (nothing external).

## Data findings (feed 225,748 lines; zones 12) and what the system does
| Finding | Count | Decision |
|---|---|---|
| Exact re-deliveries of a reportId | 8,920 | duplicate (R1) |
| Same reportId, different coordinates (+0.5°) | 5 | **first stored wins**, later = duplicate (contract: same id = same report); worth raising upstream |
| Late (older than current position) | 6,109 | track only (R2) |
| Truncated JSON / `"heartbeat"` strings | 261 / 20 | MALFORMED_JSON |
| Missing/null/empty required fields (incl. `reportId:""`) | 220 | MISSING_FIELD |
| lat/lon as `"N/A"`, `"--"`, booleans, objects, out of range (-761) | 222 | INVALID_COORDINATE |
| `yesterday`, `13/45` dates, `MM/DD/YYYY`, epoch numbers, no offset | 110 | INVALID_TIMESTAMP |
| `+04:00` offsets | 9 | accepted, normalised to UTC |
| Sentinel dates 1970-01-01 and 2031-01-01 | 6 | **rejected** INVALID_TIMESTAMP (before 2000 / more than 5 min in the future): a 2031 report would freeze the asset's position forever (configurable) |
| `0.0, 0.0` "null island" | 5 | **rejected** INVALID_COORDINATE (no-fix sentinel; would make assets jump and re-enter zones). Configurable |
| assetId: lowercase, spaces, `<script>`, SQL/path injection, 200 chars, `AST-éè` | 30 | INVALID_FIELD; never trimmed/uppercased; stored as data, never rendered as HTML |
| reportId > 64 chars | yes | INVALID_FIELD |
| headingDeg 360.0, speedKn -1, extra `altM`/`meta` | 36 / 2 / 144 | optional fields kept as received; unknown fields ignored |
| source `XYZ-9` / null | 72 / 145 | stored; CR-1 → UNKNOWN |
| **Z-08 crosses the 180° meridian** | 1 | naive reading = 358°-wide polygon covering almost everything; loader unwraps longitudes |
| Z-02 clockwise outer ring (RFC 7946) | 1 | accepted (even-odd test ignores winding), logged |
| Z-03 hole, Z-06 MultiPolygon, Z-04/Z-05 overlap, Z-11 ~3 km | — | hole excluded (its edge counts as inside), each part counts, overlapping zones each raise their own alert; Z-11 can be "jumped over" between reports — no interpolation per the rule |
| Arrival-order dependence | — | an entry seen only through a late report raises nothing (by rule R2); the alert set depends on arrival order, triggerReportId records why |

## Evidence
Measured on a developer laptop (Windows 11, Java 21, Docker 29.10.1). Full output, commands and query plans:
[docs/evidence/performance.md](docs/evidence/performance.md) and [docs/evidence/test-report.md](docs/evidence/test-report.md).

| What | Target | Measured |
|---|---|---|
| Automated tests (`mvn verify`) | every rule tested, in parallel | **23 / 23 pass**: 15 unit + 8 in `RulesIT`, which runs **two instances** on one PostgreSQL 16 and sends requests in parallel to both |
| Ingest, `replay.py --speed max`, 4 connections, empty database | ≥ 2,000 lines/s | **10,314 lines/s**, 225,748 lines in 21.9 s, 0 HTTP errors, 0 re-sent batches |
| Second replay of the same feed (R1 at full scale) | nothing changes | **0 accepted**, 224,874 duplicates, 874 rejected; 3,000 assets, 253 alerts |
| Viewport `GET /api/v1/assets?bbox=`, 500 random viewports, 264–1,000 matches | p95 ≤ 100 ms | **p95 25.9 ms** (p50 18.2 ms), measured over HTTP; the SQL itself is 2.5 ms (`EXPLAIN ANALYZE`) |
| Console, 3,000 assets at `--speed 5` (≈ 1,500 updates/s), panning and zooming | no task > 200 ms | longest main-thread task **161 ms**, 0 over 200 ms (footer `PerformanceObserver('longtask')`) |
| New-alert announcements | do not flood a screen reader | 1 alert → one message; 5 alerts at once → **one** message, 5 s apart; off → nothing announced; toggle reachable and operable by keyboard |
| CR-1 rehearsal, 2 M rows with a live writer | no downtime, no long lock | V3 50 ms, backfill ≈ 80 k rows/s, V4 0.8 s, V5 0.3 s, V6 43 ms, 0 NULLs, 188 k concurrent writes OK |

Also run end to end against the running system (one instance, local PostgreSQL 17): all 22 seeded users sign in; role
checks (401/403) for every endpoint group; R1–R6 and the full claim / release / resolve table, including 20 operators
claiming one alert at the same moment (exactly one 200, nineteen 409); zone geometry (hole, two-part zone, overlapping
zones, the zone crossing 180°, advisory zone); problem+json errors, `X-Request-Id` echo, list limits, 413/415.

## MariaDB / MySQL note
PostgreSQL-specific: partial unique index (R3) → MariaDB: generated column `active_key = IF(status IN ('OPEN','CLAIMED'),1,NULL)`
with UNIQUE(asset_id, zone_id, active_key) (NULLs don't collide). `ON CONFLICT DO NOTHING RETURNING` → `INSERT IGNORE` then read
back the ids of this batch (or per-row upsert); `unnest` array binds → multi-row VALUES. `FOR UPDATE` row locks, triggers
(audit, append-only via SIGNAL), CHECKs (MariaDB ≥10.2 enforces them) all exist. Gap-locking under REPEATABLE READ can cause more
deadlocks → use READ COMMITTED; retries already exist. `COLLATE "C"` → `utf8mb4_bin`. CR-1: MariaDB adds a nullable column
instantly (10.3+ INSTANT); NOT NULL needs a rebuild → use `ALTER … ALGORITHM=INPLACE, LOCK=NONE` or gh-ost/pt-osc.
`clock_timestamp()` → `NOW(6)`/`SYSDATE(6)`.

## Building inside the air gap (half page)
Mirror everything once, then never reach out: an internal OCI registry (e.g. Harbor/registry:2) seeded with pinned, digest-locked
base images (temurin JRE, maven, node, nginx-unprivileged, postgres); an internal Maven repository proxy (Nexus/Artifactory)
and npm registry pre-filled from `mvn dependency:go-offline` and `npm ci` lockfiles; CI runners inside the enclave pointing
only at those mirrors (settings.xml mirrorOf=*, .npmrc registry=). Patching: on the connected side, bump pins, run the full
test suite and a vulnerability scan (Trivy offline DB), produce a signed bundle + SBOM + SHA256SUMS; carry it across the gap
through the approved transfer process; verify signatures/hashes inside; promote through the internal registry; deploy with
the same rolling procedure as CR-1. Base-image OS patches follow the same path on a fixed cadence plus emergency lane.

## Limitations / incomplete
* Ingest is limited by the per-asset row lock: batches that carry reports for the same assets wait for each other.
* `asset_position` gets no HOT (in-place) updates, because every update changes indexed columns (`lat`, `lon`,
  `updated_at`); the table grows to about 6 MB for 3,000 rows (206,916 updates in one replay). Harmless at this size; at larger
  scale use a lower `fillfactor` and drive the live stream without an index on `updated_at`.
* Not yet recorded: an axe DevTools scan and a full keyboard-only claim → resolve walkthrough with a screen reader.
* The console's reconnect after a 30 s outage is implemented (back-off, watchdog, snapshot re-read) but its evidence is from
  the code path, not a recorded browser run.
* No Kubernetes manifests / CI pipeline (Could). Console has no basemap (not required). Token is kept in sessionStorage (XSS trade-off; CSP restricts to self).
* Live stream: a transaction slower than the 3 s overlap window can be missed until the 30 s snapshot re-read.

## Effort
About **7 hours** of focused work over 2 days (13–14 Dec 2026), with AI assistance throughout.

| Area | Hours |
|---|---|
| Development with AI assistance: backend, rules R1–R6, console, and the CR-1 change (v1.1.0) | 4 |
| Testing: automated tests, end-to-end checks, measurements and evidence | 2 |
| Offline bundle: images, compose, INSTALL.md, release | 1 |

**Hardest part:** the console's UI design. Getting the layout, map styling and alert panel right took several rounds of
prompting the AI for UI changes and checking each result in the browser; generated UI code also compiled but failed at
runtime twice (see the AI disclosure, cases 1 and 2), which only showed up when the map was checked in the browser.

Deliberate trade-offs: no basemap, no Kubernetes or CI pipeline, live updates by database polling instead of a message
broker (see the decisions and limitations above).

## AI-assisted development disclosure
**Tools.** Claude (Anthropic), used in two ways: as a coding agent in a sandboxed build environment (no Docker daemon,
no Maven Central) for the first design and implementation, and as Claude Code on my laptop to build, run, test and fix the
system against real PostgreSQL and Docker. Commits it helped write carry a `Co-Authored-By: Claude` trailer.

**How.** I set the design constraints (rules in the database, no in-memory state across instances, no extra components,
nothing fetched from another host), asked for code and tests per rule, and accepted changes only after running them:
the unit and two-instance tests, an end-to-end script against the running API, full replays of the feed and checks in the
browser. I read every migration and every rule-critical SQL statement myself.

**Rules files.** None. No `CLAUDE.md`, `AGENTS.md` or similar instruction file was given to the agent; instructions were
given in conversation.

**Cases where the output was wrong, how I noticed, what I changed**
1. **Zone outlines never drawn.** The generated map style used a data-driven `line-dasharray` to draw RESTRICTED zones
   solid and ADVISORY zones dashed. TypeScript compiled it, but MapLibre rejects that expression at runtime, so the outline
   layer was never added. Noticed as a console error while checking the map in the browser. Fixed by using two filtered
   layers, one per class (`console/src/MapView.tsx`).
2. **Zones sometimes missing on first load.** The code drew zones only if `map.isStyleLoaded()` was true, otherwise it
   waited for the `load` event. `isStyleLoaded()` is briefly false while any GeoJSON source is parsing, and `load` never
   fires twice, so zones that arrived in that window were never drawn. Noticed because three reloads showed 0 zone labels.
   Fixed by testing whether the zones source exists, and verified with repeated reloads (12 labels each time).
3. **Package restructure broke the code.** A generated script that rewrote imports used a comment-stripping regex
   (`//.*` with dot-all) that swallowed whole files, so imports were missed; re-running it also renamed a new JPA entity
   `Report` to the domain record's name `PositionReport`. Caught by the compiler and by reading the diff; the script was fixed,
   the wrong renames reverted, and the build and all tests re-run.
4. **Integration tests did not start on this laptop.** Testcontainers' Docker client asked for API version 1.32, which
   Docker 29 refuses. The generated tests had never been run against a real daemon. Fixed with
   `src/test/resources/docker-java.properties` (`api.version=1.44`).
5. **Unverified claims in the documentation.** The README's evidence and limitation sections were written in the
   sandbox, before anything had run on real infrastructure, and stated targets rather than measurements. An early ingest
   figure (≈ 23,000 lines/s) was also taken on a database that already held part of the feed; re-measured on an empty
   database it is 10,314 lines/s, which is the number reported above.
