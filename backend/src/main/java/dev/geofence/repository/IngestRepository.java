package dev.geofence.repository;

import dev.geofence.model.ParsedLine;
import dev.geofence.model.PositionReport;
import dev.geofence.service.PositionPlanner;
import java.sql.Array;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Set-based SQL for one ingest transaction: each step is one statement for the whole batch
 * (arrays + unnest), so a 1,000-line batch costs a handful of round trips, not thousands.
 * Must be called inside a transaction (IngestService owns the boundary).
 */
@Repository
public class IngestRepository {

    private final JdbcTemplate jdbc;

    public IngestRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** R1: returns the ids actually inserted. A reportId already stored, by any instance at any
     *  time, conflicts and is skipped. Callers pass reports sorted by reportId so that concurrent
     *  transactions take unique-index locks in the same order. */
    public Set<String> insertReports(List<PositionReport> reports) {
        if (reports.isEmpty()) {
            return Set.of();
        }
        String sql = """
                INSERT INTO report (report_id, asset_id, observed_at, lat, lon, kind, speed_kn, heading_deg, source, source_type)
                SELECT u.*, report_source_type(u.source)
                FROM unnest(?::varchar[], ?::varchar[], ?::timestamptz[], ?::float8[], ?::float8[],
                            ?::varchar[], ?::float8[], ?::float8[], ?::varchar[])
                     AS u(report_id, asset_id, observed_at, lat, lon, kind, speed_kn, heading_deg, source)
                ON CONFLICT (report_id) DO NOTHING
                RETURNING report_id
                """;
        Set<String> inserted = new HashSet<>();
        jdbc.query(con -> {
            PreparedStatement ps = con.prepareStatement(sql);
            bindReports(con, ps, 1, reports);
            return ps;
        }, rs -> {
            inserted.add(rs.getString(1));
        });
        return inserted;
    }

    /** R2: row locks on the current positions, always taken in asset_id order (no lock-order deadlocks
     *  between parallel batches, on either instance). */
    public Map<String, PositionPlanner.Current> lockPositions(Collection<String> assetIds) {
        Map<String, PositionPlanner.Current> out = new HashMap<>();
        if (assetIds.isEmpty()) {
            return out;
        }
        String sql = """
                SELECT asset_id, report_id, observed_at, lat, lon
                FROM asset_position
                WHERE asset_id = ANY(?::varchar[])
                ORDER BY asset_id
                FOR UPDATE
                """;
        jdbc.query(con -> {
            PreparedStatement ps = con.prepareStatement(sql);
            ps.setArray(1, con.createArrayOf("varchar", assetIds.toArray()));
            return ps;
        }, rs -> {
            out.put(rs.getString(1), new PositionPlanner.Current(rs.getString(2),
                    rs.getTimestamp(3).toInstant(), rs.getDouble(4), rs.getDouble(5)));
        });
        return out;
    }

    /** First position of new assets. Returns the asset ids we created; an id missing from the result
     *  was created concurrently by another transaction and must be locked and re-planned. */
    public Set<String> insertNewPositions(List<PositionReport> positions) {
        if (positions.isEmpty()) {
            return Set.of();
        }
        String sql = """
                INSERT INTO asset_position (asset_id, report_id, observed_at, lat, lon, kind, speed_kn, heading_deg, source)
                SELECT u.asset_id, u.report_id, u.observed_at, u.lat, u.lon, u.kind, u.speed_kn, u.heading_deg, u.source
                FROM unnest(?::varchar[], ?::varchar[], ?::timestamptz[], ?::float8[], ?::float8[],
                            ?::varchar[], ?::float8[], ?::float8[], ?::varchar[])
                     AS u(report_id, asset_id, observed_at, lat, lon, kind, speed_kn, heading_deg, source)
                ORDER BY u.asset_id
                ON CONFLICT (asset_id) DO NOTHING
                RETURNING asset_id
                """;
        Set<String> created = new HashSet<>();
        jdbc.query(con -> {
            PreparedStatement ps = con.prepareStatement(sql);
            bindReports(con, ps, 1, positions);
            return ps;
        }, rs -> {
            created.add(rs.getString(1));
        });
        return created;
    }

    /** Moves current positions. The WHERE clause repeats the R2 rule as a guard in the database:
     *  even a wrong plan can never move a position backwards in event time. */
    public int updatePositions(List<PositionReport> positions) {
        if (positions.isEmpty()) {
            return 0;
        }
        String sql = """
                UPDATE asset_position p
                SET report_id = u.report_id, observed_at = u.observed_at, lat = u.lat, lon = u.lon,
                    kind = u.kind, speed_kn = u.speed_kn, heading_deg = u.heading_deg, source = u.source,
                    updated_at = clock_timestamp()
                FROM unnest(?::varchar[], ?::varchar[], ?::timestamptz[], ?::float8[], ?::float8[],
                            ?::varchar[], ?::float8[], ?::float8[], ?::varchar[])
                     AS u(report_id, asset_id, observed_at, lat, lon, kind, speed_kn, heading_deg, source)
                WHERE p.asset_id = u.asset_id
                  AND (p.observed_at < u.observed_at
                       OR (p.observed_at = u.observed_at AND p.report_id COLLATE "C" < u.report_id COLLATE "C"))
                """;
        return jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(sql);
            bindReports(con, ps, 1, positions);
            return ps;
        });
    }

    /** R3: the partial unique index decides. An entry while an OPEN/CLAIMED alert exists for the
     *  same asset and zone inserts nothing. The audit row (OPENED) is written by the trigger (R5). */
    public int openAlerts(List<PositionPlanner.Entry> entries) {
        if (entries.isEmpty()) {
            return 0;
        }
        String sql = """
                INSERT INTO alert (asset_id, zone_id, status, trigger_report_id, trigger_observed_at, last_actor)
                SELECT u.asset_id, u.zone_id, 'OPEN', u.report_id, u.observed_at, 'system'
                FROM unnest(?::varchar[], ?::varchar[], ?::varchar[], ?::timestamptz[]) WITH ORDINALITY
                     AS u(asset_id, zone_id, report_id, observed_at, ord)
                ORDER BY u.ord
                ON CONFLICT (asset_id, zone_id) WHERE status IN ('OPEN', 'CLAIMED') DO NOTHING
                """;
        return jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(sql);
            int n = entries.size();
            Object[] asset = new Object[n], zone = new Object[n], report = new Object[n], at = new Object[n];
            for (int i = 0; i < n; i++) {
                PositionPlanner.Entry e = entries.get(i);
                asset[i] = e.assetId();
                zone[i] = e.zoneId();
                report[i] = e.trigger().reportId();
                at[i] = e.trigger().observedAt().toString();
            }
            ps.setArray(1, con.createArrayOf("varchar", asset));
            ps.setArray(2, con.createArrayOf("varchar", zone));
            ps.setArray(3, con.createArrayOf("varchar", report));
            ps.setArray(4, con.createArrayOf("text", at));
            return ps;
        });
    }

    public void insertRejections(String requestId, List<ParsedLine.Rejected> rejected) {
        if (rejected.isEmpty()) {
            return;
        }
        String sql = """
                INSERT INTO rejected_line (request_id, line_no, code, detail, raw_line, raw_length)
                SELECT ?, u.line_no, u.code, u.detail, u.raw_line, u.raw_length
                FROM unnest(?::int[], ?::varchar[], ?::varchar[], ?::varchar[], ?::int[])
                     AS u(line_no, code, detail, raw_line, raw_length)
                """;
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(sql);
            int n = rejected.size();
            Object[] line = new Object[n], code = new Object[n], detail = new Object[n], raw = new Object[n],
                    len = new Object[n];
            for (int i = 0; i < n; i++) {
                ParsedLine.Rejected r = rejected.get(i);
                line[i] = r.line();
                code[i] = r.code().name();
                detail[i] = truncate(r.detail(), 500);
                raw[i] = truncate(storableCopy(r.raw()), 2000);
                len[i] = r.raw().length();
            }
            ps.setString(1, requestId);
            ps.setArray(2, con.createArrayOf("int4", line));
            ps.setArray(3, con.createArrayOf("varchar", code));
            ps.setArray(4, con.createArrayOf("varchar", detail));
            ps.setArray(5, con.createArrayOf("varchar", raw));
            ps.setArray(6, con.createArrayOf("int4", len));
            return ps;
        });
    }

    public void addCounters(int shard, long received, long accepted, long duplicates, long rejected) {
        jdbc.update("""
                UPDATE ingest_counter
                SET received = received + ?, accepted = accepted + ?, duplicates = duplicates + ?, rejected = rejected + ?
                WHERE shard = ?
                """, received, accepted, duplicates, rejected, shard);
    }

    /** Binds the 9 report columns in the order: report_id, asset_id, observed_at, lat, lon, kind,
     *  speed_kn, heading_deg, source. */
    static int bindReports(Connection con, PreparedStatement ps, int first, List<PositionReport> rs)
            throws SQLException {
        int n = rs.size();
        Object[] rid = new Object[n], aid = new Object[n], at = new Object[n], kind = new Object[n], src = new Object[n];
        Double[] lat = new Double[n], lon = new Double[n], speed = new Double[n], heading = new Double[n];
        for (int i = 0; i < n; i++) {
            PositionReport r = rs.get(i);
            rid[i] = r.reportId();
            aid[i] = r.assetId();
            at[i] = r.observedAt().toString();
            lat[i] = r.lat();
            lon[i] = r.lon();
            kind[i] = r.kind();
            speed[i] = r.speedKn();
            heading[i] = r.headingDeg();
            src[i] = r.source();
        }
        List<Array> arrays = new ArrayList<>(List.of(
                con.createArrayOf("varchar", rid), con.createArrayOf("varchar", aid), con.createArrayOf("text", at),
                con.createArrayOf("float8", lat), con.createArrayOf("float8", lon), con.createArrayOf("varchar", kind),
                con.createArrayOf("float8", speed), con.createArrayOf("float8", heading),
                con.createArrayOf("varchar", src)));
        int i = first;
        for (Array a : arrays) {
            ps.setArray(i++, a);
        }
        return i;
    }

    static String truncate(String s, int max) {
        if (s == null || s.length() <= max) {
            return s;
        }
        int end = max;
        if (Character.isHighSurrogate(s.charAt(end - 1))) {
            end--;
        }
        return s.substring(0, end);
    }

    /** Rejected lines are kept as evidence, but PostgreSQL cannot store NUL or unpaired surrogates. */
    static String storableCopy(String s) {
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\u0000') {
                b.append('�');
            } else if (Character.isHighSurrogate(c) && i + 1 < s.length() && Character.isLowSurrogate(s.charAt(i + 1))) {
                b.append(c).append(s.charAt(++i));
            } else if (Character.isSurrogate(c)) {
                b.append('�');
            } else {
                b.append(c);
            }
        }
        return b.toString();
    }
}
