package dev.geofence.repository;

import dev.geofence.dto.StatsResponse;
import java.sql.Timestamp;
import java.time.Instant;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Running totals, database health and the database clock. */
@Repository
public class StatsRepository {

    private final JdbcTemplate jdbc;

    public StatsRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public boolean databaseUp() {
        try {
            return Integer.valueOf(1).equals(jdbc.queryForObject("SELECT 1", Integer.class));
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** The database's clock: one clock for both instances (live stream watermarks). */
    public Instant now() {
        return jdbc.queryForObject("SELECT clock_timestamp()", Timestamp.class).toInstant();
    }

    /** Sum of the 16 ingest_counter shards: received, accepted, duplicates, rejected. */
    public long[] ingestTotals() {
        return jdbc.queryForObject("""
                SELECT coalesce(sum(received),0), coalesce(sum(accepted),0), coalesce(sum(duplicates),0),
                       coalesce(sum(rejected),0) FROM ingest_counter""",
                (rs, n) -> new long[] {rs.getLong(1), rs.getLong(2), rs.getLong(3), rs.getLong(4)});
    }

    public long assetCount() {
        return jdbc.queryForObject("SELECT count(*) FROM asset_position", Long.class);
    }

    public StatsResponse.AlertCounts alertCounts() {
        long[] c = new long[3];
        jdbc.query("SELECT status, count(*) FROM alert GROUP BY status", rs -> {
            switch (rs.getString(1)) {
                case "OPEN" -> c[0] = rs.getLong(2);
                case "CLAIMED" -> c[1] = rs.getLong(2);
                case "RESOLVED" -> c[2] = rs.getLong(2);
                default -> { /* the CHECK constraint allows no other status */ }
            }
        });
        return new StatsResponse.AlertCounts(c[0], c[1], c[2]);
    }
}
