package dev.geofence.repository;

import dev.geofence.entity.AssetPosition;
import dev.geofence.entity.Report;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Current positions and tracks. Plain SQL on purpose: the viewport query is the hot read path
 * (target p95 under 100 ms for 1,000 matches) and is shaped to use asset_position_lat_lon_idx.
 * Rows are mapped to the {@link AssetPosition} and {@link Report} entities.
 */
@Repository
public class AssetRepository {

    private static final String POS_COLS = "asset_id, kind, report_id, observed_at, lat, lon, speed_kn, heading_deg, source";

    private final JdbcTemplate jdbc;

    public AssetRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    static AssetPosition position(ResultSet rs, int n) throws SQLException {
        return new AssetPosition(rs.getString("asset_id"), rs.getString("report_id"),
                rs.getTimestamp("observed_at").toInstant(), rs.getDouble("lat"), rs.getDouble("lon"),
                rs.getString("kind"), (Double) rs.getObject("speed_kn"), (Double) rs.getObject("heading_deg"),
                rs.getString("source"));
    }

    /** bbox: minLon > maxLon means the box crosses the 180 degree meridian (RFC 7946 5.2). */
    public List<AssetPosition> inBox(double minLon, double minLat, double maxLon, double maxLat, int limit) {
        String lonClause = minLon <= maxLon ? "lon BETWEEN ? AND ?" : "(lon >= ? OR lon <= ?)";
        return jdbc.query("SELECT " + POS_COLS + " FROM asset_position WHERE lat BETWEEN ? AND ? AND " + lonClause
                + " ORDER BY asset_id LIMIT ?", AssetRepository::position, minLat, maxLat, minLon, maxLon, limit);
    }

    public Optional<AssetPosition> one(String assetId) {
        return jdbc.query("SELECT " + POS_COLS + " FROM asset_position WHERE asset_id = ?", AssetRepository::position,
                assetId).stream().findFirst();
    }

    /** Stored reports of one asset, oldest observedAt first. source_type is derived on the fly for
     *  rows the CR-1 backfill has not reached yet, so the answer is the same before and after it. */
    public List<Report> track(String assetId, Instant from, Instant to, String sourceType, int limit) {
        StringBuilder sql = new StringBuilder("""
                SELECT report_id, observed_at, lat, lon, source, coalesce(source_type, report_source_type(source)) AS st
                FROM report WHERE asset_id = ?""");
        List<Object> args = new ArrayList<>(List.of(assetId));
        if (from != null) { sql.append(" AND observed_at >= ?"); args.add(Timestamp.from(from)); }
        if (to != null) { sql.append(" AND observed_at <= ?"); args.add(Timestamp.from(to)); }
        if (sourceType != null) { sql.append(" AND coalesce(source_type, report_source_type(source)) = ?"); args.add(sourceType); }
        sql.append(" ORDER BY observed_at, report_id LIMIT ?");
        args.add(limit);
        return jdbc.query(sql.toString(), (rs, n) -> new Report(rs.getString("report_id"),
                rs.getTimestamp("observed_at").toInstant(), rs.getDouble("lat"), rs.getDouble("lon"),
                rs.getString("source"), rs.getString("st")), args.toArray());
    }

    /** Compact rows for the live stream: [assetId, lat, lon, headingDeg, observedAtMs, kind]. */
    public List<Object[]> changedSince(Instant since) {
        return jdbc.query("""
                SELECT asset_id, lat, lon, heading_deg, observed_at, kind FROM asset_position
                WHERE updated_at > ?""", (rs, n) -> new Object[] {rs.getString(1), rs.getDouble(2), rs.getDouble(3),
                rs.getObject(4), rs.getTimestamp(5).toInstant().toEpochMilli(), rs.getString(6)}, Timestamp.from(since));
    }

    public List<double[]> allPositions(List<String> idsOut) {
        return jdbc.query("SELECT asset_id, lat, lon FROM asset_position ORDER BY asset_id", (rs, n) -> {
            idsOut.add(rs.getString(1));
            return new double[] {rs.getDouble(2), rs.getDouble(3)};
        });
    }
}
