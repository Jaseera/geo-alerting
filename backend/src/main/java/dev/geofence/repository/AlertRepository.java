package dev.geofence.repository;

import dev.geofence.entity.Alert;
import dev.geofence.model.AlertStatus;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/**
 * Alert reads and the three lifecycle writes, in explicit SQL. Writes stay out of JPA on purpose:
 * {@link #lock} is a {@code SELECT ... FOR UPDATE} (R4), every UPDATE is guarded by the expected
 * status, and the audit row is written by the database trigger in the same transaction (R5).
 * Rows are mapped to the {@link Alert} entity.
 */
@Repository
public class AlertRepository {

    static final String COLS = """
            alert_id, asset_id, zone_id, status, opened_at, trigger_report_id, trigger_observed_at,
            claimed_by, claimed_at, resolved_by, resolved_at, resolution_note, version""";

    static final RowMapper<Alert> MAPPER = AlertRepository::map;

    private final JdbcTemplate jdbc;

    public AlertRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    static Alert map(ResultSet rs, int n) throws SQLException {
        return new Alert(rs.getLong("alert_id"), rs.getString("asset_id"), rs.getString("zone_id"),
                AlertStatus.valueOf(rs.getString("status")), ts(rs, "opened_at"), rs.getString("trigger_report_id"),
                ts(rs, "trigger_observed_at"), rs.getString("claimed_by"), ts(rs, "claimed_at"),
                rs.getString("resolved_by"), ts(rs, "resolved_at"), rs.getString("resolution_note"), rs.getInt("version"));
    }

    static Instant ts(ResultSet rs, String col) throws SQLException {
        Timestamp t = rs.getTimestamp(col);
        return t == null ? null : t.toInstant();
    }

    public Optional<Alert> find(long id) {
        return jdbc.query("SELECT " + COLS + " FROM alert WHERE alert_id = ?", MAPPER, id).stream().findFirst();
    }

    /** R4: the row lock serialises concurrent commands on one alert, on any instance. */
    public Optional<Alert> lock(long id) {
        return jdbc.query("SELECT " + COLS + " FROM alert WHERE alert_id = ? FOR UPDATE", MAPPER, id).stream().findFirst();
    }

    public void claim(long id, String user) {
        jdbc.update("""
                UPDATE alert SET status = 'CLAIMED', claimed_by = ?, claimed_at = clock_timestamp(), last_actor = ?,
                       version = version + 1, updated_at = clock_timestamp()
                WHERE alert_id = ? AND status = 'OPEN'""", user, user, id);
    }

    public void release(long id, String user) {
        jdbc.update("""
                UPDATE alert SET status = 'OPEN', claimed_by = NULL, claimed_at = NULL, last_actor = ?,
                       version = version + 1, updated_at = clock_timestamp()
                WHERE alert_id = ? AND status = 'CLAIMED'""", user, id);
    }

    public void resolve(long id, String user, String note) {
        jdbc.update("""
                UPDATE alert SET status = 'RESOLVED', resolved_by = ?, resolved_at = clock_timestamp(),
                       resolution_note = ?, last_actor = ?, version = version + 1, updated_at = clock_timestamp()
                WHERE alert_id = ? AND status = 'CLAIMED'""", user, note, user, id);
    }

    public List<Alert> list(AlertStatus status, String assetId, String zoneId, long after, int limit) {
        StringBuilder sql = new StringBuilder("SELECT " + COLS + " FROM alert WHERE alert_id > ?");
        List<Object> args = new ArrayList<>(List.of(after));
        if (status != null) { sql.append(" AND status = ?"); args.add(status.name()); }
        if (assetId != null) { sql.append(" AND asset_id = ?"); args.add(assetId); }
        if (zoneId != null) { sql.append(" AND zone_id = ?"); args.add(zoneId); }
        sql.append(" ORDER BY alert_id LIMIT ?");
        args.add(limit);
        return jdbc.query(sql.toString(), MAPPER, args.toArray());
    }

    public List<Alert> changedSince(Instant since) {
        return jdbc.query("SELECT " + COLS + " FROM alert WHERE updated_at > ? ORDER BY alert_id",
                MAPPER, Timestamp.from(since));
    }
}
