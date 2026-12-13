package dev.geofence.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Secrets shared by all instances through the database (table app_secret). */
@Repository
public class AppSecretRepository {

    private final JdbcTemplate jdbc;

    public AppSecretRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Stores {@code candidate} unless a value exists, then returns the stored value. Whichever instance
     *  starts first wins; every instance ends up with the same value. Call inside a transaction. */
    public String getOrCreate(String name, String candidate) {
        jdbc.update("INSERT INTO app_secret (name, value) VALUES (?, ?) ON CONFLICT (name) DO NOTHING", name, candidate);
        return jdbc.queryForObject("SELECT value FROM app_secret WHERE name = ?", String.class, name);
    }
}
