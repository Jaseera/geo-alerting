# Geofence alerting — live positions, restricted-zone alerts, air-gapped delivery

Java 21 / Spring Boot 3.5 / PostgreSQL 16 backend (2 instances), React 18 + TypeScript (strict) + MapLibre console,
nginx load balancer, delivered as an offline Docker bundle. Contract: `api/openapi.yaml` (1.1.0).

## Run
* **Offline (target):** see [INSTALL.md](INSTALL.md). Five commands, port 8080.
* **Online (developer):** `cd backend && mvn verify` (unit + integration tests, needs Docker for Testcontainers; report in
  `backend/target/surefire-reports`). `cd console && npm ci && npm run build`. Bundle: `scripts/build-bundle.sh 1.1.0`.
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
* **Verified in the build environment** (no Docker/Maven Central there): schema + every rule's SQL run against PostgreSQL 16 with
  parallel clients — 20 parallel deliveries → exactly 3 of 3 rows; 20 parallel opens → 1 active alert, 1 OPENED audit; 20
  parallel claims → exactly 1 winner; audit UPDATE refused; illegal transition refused; re-entry after resolve opens a new alert.
  Pure core (geometry incl. antimeridian/hole, planner, tokens, PBKDF2) compiled and checked with `javac`. Console: `tsc` strict + build clean.
  CR-1 rehearsed on 2 M rows with a live writer: V3 50 ms, backfill 80 k rows/s, V4 0.8 s, V5 0.3 s, V6 43 ms, 0 NULLs, 188 k concurrent writes OK.
* **To produce on your laptop before submitting** (fill in): ingest lines/s at `--speed max`, 4 connections
  (`ingest_lines_total`, replay output); viewport p95 (`ab`/`hey`/python loop on `/api/v1/assets?bbox=…`, plus
  `EXPLAIN ANALYZE`); frontend profile at `--speed 5` (footer shows longest main-thread task; Chrome Performance panel);
  axe DevTools + keyboard-only walkthrough; `mvn verify` report.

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
* Not executed end-to-end in my build environment (no Docker daemon, Maven Central blocked): Spring wiring, the Testcontainers
  suite, the images and the bundle must be built and run on your laptop — expect a few compile/wiring fixes.
* Performance numbers above are to be measured on your laptop. Single-row hot spot: `asset_position` locks serialize batches that touch the same assets.
* No Kubernetes manifests / CI pipeline (Could). Console has no basemap (not required). Token is kept in sessionStorage (XSS trade-off; CSP restricts to self).
* Live stream: a transaction slower than the 3 s overlap window can be missed until the 30 s snapshot re-read.

## Effort
_Fill in your real hours._

## AI-assisted development disclosure
_Fill in honestly: tools used, how, at least three concrete cases where output was wrong and how you caught it, and any rules files given to an agent._
