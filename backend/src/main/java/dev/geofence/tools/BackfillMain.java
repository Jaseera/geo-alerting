package dev.geofence.tools;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

/**
 * APP_MODE=backfill (CR-1 step 3). Fills report.source_type for rows written before step 1.
 *
 * Keyset over the primary key, one short transaction per chunk: each chunk locks at most
 * BACKFILL_CHUNK rows for a few milliseconds and never the table. Throttled to BACKFILL_MAX_ROWS_PER_SEC
 * and pauses while the database is busy (other active sessions above BACKFILL_MAX_ACTIVE).
 * Resumable: progress is committed with each chunk; stop it at any time (docker compose stop / Ctrl-C)
 * and run it again to continue.
 */
public final class BackfillMain {

    private static final String JOB = "cr1-source-type";

    private BackfillMain() {
    }

    public static int run() {
        int chunk = Integer.parseInt(MigrateMain.env("BACKFILL_CHUNK", "5000"));
        int maxRate = Integer.parseInt(MigrateMain.env("BACKFILL_MAX_ROWS_PER_SEC", "20000"));
        int maxActive = Integer.parseInt(MigrateMain.env("BACKFILL_MAX_ACTIVE", "8"));
        try (Connection c = DriverManager.getConnection(
                MigrateMain.env("SPRING_DATASOURCE_URL", "jdbc:postgresql://db:5432/geofence"),
                MigrateMain.env("SPRING_DATASOURCE_USERNAME", "geofence"), MigrateMain.password())) {
            c.setAutoCommit(false);
            try (Statement s = c.createStatement()) {
                s.execute("SET lock_timeout = '2s'");
                s.execute("SET statement_timeout = '30s'");
                s.execute("INSERT INTO backfill_progress (job, last_key) VALUES ('" + JOB + "', '') ON CONFLICT DO NOTHING");
            }
            c.commit();
            String last;
            long done;
            try (Statement s = c.createStatement();
                 ResultSet rs = s.executeQuery("SELECT last_key, rows_done FROM backfill_progress WHERE job = '" + JOB + "'")) {
                rs.next();
                last = rs.getString(1);
                done = rs.getLong(2);
            }
            c.commit();
            long started = System.nanoTime();
            long startDone = done;
            log("start", done, last, 0);
            PreparedStatement next = c.prepareStatement(
                    "SELECT max(report_id) FROM (SELECT report_id FROM report WHERE report_id > ? "
                            + "ORDER BY report_id LIMIT ?) k");
            PreparedStatement upd = c.prepareStatement(
                    "UPDATE report SET source_type = report_source_type(source) WHERE report_id > ? "
                            + "AND report_id <= ? AND source_type IS NULL");
            PreparedStatement prog = c.prepareStatement(
                    "UPDATE backfill_progress SET last_key = ?, rows_done = rows_done + ?, updated_at = clock_timestamp() WHERE job = ?");
            PreparedStatement busy = c.prepareStatement(
                    "SELECT count(*) FROM pg_stat_activity WHERE state = 'active' AND pid <> pg_backend_pid()");
            while (true) {
                next.setString(1, last);
                next.setInt(2, chunk);
                String upto;
                try (ResultSet rs = next.executeQuery()) {
                    rs.next();
                    upto = rs.getString(1);
                }
                if (upto == null) {
                    break;
                }
                upd.setString(1, last);
                upd.setString(2, upto);
                int n = upd.executeUpdate();
                prog.setString(1, upto);
                prog.setInt(2, n);
                prog.setString(3, JOB);
                prog.executeUpdate();
                c.commit();
                last = upto;
                done += n;

                // Throttle: rate cap, and back off while live traffic is heavy.
                double elapsed = (System.nanoTime() - started) / 1e9;
                double ahead = (done - startDone) / (double) maxRate - elapsed;
                if (ahead > 0) {
                    Thread.sleep((long) (ahead * 1000));
                }
                try (ResultSet rs = busy.executeQuery()) {
                    rs.next();
                    if (rs.getInt(1) > maxActive) {
                        Thread.sleep(500);
                    }
                }
                c.commit();
                if ((done / chunk) % 20 == 0) {
                    log("progress", done, last, (done - startDone) / Math.max(0.001, elapsed));
                }
            }
            try (Statement s = c.createStatement()) {
                s.executeUpdate("UPDATE backfill_progress SET finished = true, updated_at = clock_timestamp() WHERE job = '" + JOB + "'");
            }
            c.commit();
            log("finished", done, last, (done - startDone) / Math.max(0.001, (System.nanoTime() - started) / 1e9));
            return 0;
        } catch (SQLException | java.io.IOException e) {
            System.err.println("{\"level\":\"ERROR\",\"message\":\"backfill stopped: " + e.getMessage().replace("\"", "'")
                    + "\",\"hint\":\"run again to resume\"}");
            return 1;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return 1;
        }
    }

    private static void log(String event, long done, String last, double rate) {
        System.out.printf("{\"level\":\"INFO\",\"message\":\"backfill %s\",\"rowsDone\":%d,\"lastKey\":\"%s\",\"rowsPerSec\":%.0f}%n",
                event, done, last.replace("\"", ""), rate);
    }
}
