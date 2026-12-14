# Performance evidence

Measured on 14 Dec 2026 on a developer laptop (Windows 11, Java 21, Docker 29.10.1). One backend instance
(`java -jar geofence-api.jar`, local profile) against an **empty** throwaway PostgreSQL 16.10 container
(`postgres:16.10-alpine`), loaded only by the runs below.

## Ingest — target: at least 2,000 lines/s, `replay.py --speed max`, 4 connections

```
$ python3 tools/replay.py --base-url http://localhost:18080 --speed max --connections 4

## Run 1: empty database
done: 225748 lines in 21.9 s (10314 lines/s)
{"batches": 903, "received": 225748, "accepted": 215954, "duplicates": 8920, "rejected": 874,
 "httpErrors": 0, "retries": 0, "failedBatches": 0}

## Run 2: the same feed again (every line already stored)
done: 225748 lines in 7.0 s (32028 lines/s)
{"batches": 903, "received": 225748, "accepted": 0, "duplicates": 224874, "rejected": 874,
 "httpErrors": 0, "retries": 0, "failedBatches": 0}
```

* **10,314 lines/s** sustained on an empty database: about 5× the target, with 0 HTTP errors and no re-sent batches.
* The second replay is the R1 check at full scale: **0 accepted**, every valid line a duplicate, every bad line rejected again.
  `GET /api/v1/stats` afterwards: 3,000 assets, 253 OPEN alerts.
* The second run is faster because a duplicate stops at the primary key: no position lock, no planning, no alert insert.
* **Bottleneck:** the per-asset row lock on `asset_position`. Batches that carry reports for the same assets wait for each
  other, and every accepted report rewrites its asset's row (see "Table churn" below). Parsing is outside the transaction
  and inserts are set-based (`unnest` arrays), so a 1,000-line batch costs a handful of round trips.

## Viewport query — target: p95 within 100 ms when up to 1,000 assets match

500 sequential `GET /api/v1/assets?bbox=…&limit=1000` requests, random viewports covering 35–65 % of the area the feed's
assets occupy, timed by the client over HTTP (includes the bearer-token check and JSON serialisation):

```
3000 assets, matches per request 264..1000 (median 642)
p50 18.2 ms, p95 25.9 ms, p99 36.7 ms, max 102.9 ms
```

**p95 25.9 ms** against the 100 ms target.

### Query plan

```
EXPLAIN (ANALYZE, BUFFERS) SELECT asset_id, kind, report_id, observed_at, lat, lon, speed_kn, heading_deg, source
FROM asset_position WHERE lat BETWEEN 33.5 AND 38.6 AND lon BETWEEN 169.5 AND 175.0 ORDER BY asset_id LIMIT 1000;

 Limit  (actual time=2.231..2.340 rows=629 loops=1)
   ->  Sort  (Sort Key: asset_id, Sort Method: quicksort  Memory: 108kB)
         ->  Seq Scan on asset_position  (actual time=0.579..1.476 rows=629 loops=1)
               Filter: ((lat >= 33.5) AND (lat <= 38.6) AND (lon >= 169.5) AND (lon <= 175))
               Rows Removed by Filter: 2371
               Buffers: shared hit=776
 Execution Time: 2.455 ms
```

With 3,000 rows and a viewport matching about 20 % of them, PostgreSQL correctly prefers a sequential scan over the
`(lat, lon)` index; the query itself takes 2.5 ms, and most of the HTTP time is JSON serialisation. The index is there for
larger tables and small viewports.

### Table churn (an honest finding)

```
asset_position: n_live_tup 3000, n_tup_upd 206916, n_tup_hot_upd 0, size 6208 kB (stays after VACUUM)
```

None of the 206,916 position updates was a HOT (in-place) update, because every update changes indexed columns
(`lat`, `lon`, `updated_at`). The table and its indexes therefore grow to about 776 pages for 3,000 rows; vacuum makes the
space reusable but does not shrink the file. It does not threaten the targets at this size. At larger scale: a lower
`fillfactor` on `asset_position`, and moving the live-stream watermark off an index on `updated_at`.

## Console — target: no main-thread task longer than 200 ms at 5× replay

3,000 assets, `replay.py --speed 5` (about 1,500 position updates/s), console open on the live map and alert panel while
panning and zooming. The footer reads every long task from a `PerformanceObserver('longtask')`:

```
Longest main-thread task: 161 ms · tasks over 200 ms: 0
```

Why it stays smooth: positions go into a plain `Map` outside React; the map's GeoJSON source is rebuilt at most every
500 ms and only when something changed; tiling runs in MapLibre's web worker; React re-renders only the alert list.

## Accessibility checks of the alert workflow

Run in the console with `op01` signed in, alerts raised on demand by a test script:

| Check | Result |
|---|---|
| One new alert | hidden status region (`role="status"`, `aria-live="polite"`) received "New alert: … entered Alpha Range." |
| Five alerts in one batch | **one** message, "5 new alerts, first … in Alpha Range.", 5.0 s after the previous one (no flooding) |
| Announcements off | 4 new alerts appeared in the list, nothing announced |
| Keyboard (Announcements button) | reached with Tab / Shift+Tab; 3 px amber focus outline; Enter toggles; `aria-pressed` follows |

Not yet recorded here: a full keyboard-only claim → resolve walkthrough with a screen reader, and an axe DevTools scan.
