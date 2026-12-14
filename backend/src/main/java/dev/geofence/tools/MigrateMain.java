package dev.geofence.tools;

import java.nio.file.Files;
import java.nio.file.Path;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.flywaydb.core.api.output.MigrateResult;

/**
 * APP_MODE=migrate: apply versioned migrations up to APP_MIGRATE_TARGET ("latest" or a version
 * such as 3) and exit. Kept out of the server so a schema step is always an explicit, separately
 * verifiable operator action (rolling upgrades, docs/CR-1.md).
 */
public final class MigrateMain {

    private MigrateMain() {
    }

    public static int run() {
        try {
            String target = env("APP_MIGRATE_TARGET", "latest");
            Flyway flyway = Flyway.configure()
                    .dataSource(env("SPRING_DATASOURCE_URL", "jdbc:postgresql://db:5432/geofence"),
                            env("SPRING_DATASOURCE_USERNAME", "geofence"), password())
                    .locations("classpath:db/migration")
                    .target(MigrationVersion.fromVersion(target))
                    .connectRetries(30)
                    .load();
            MigrateResult r = flyway.migrate();
            System.out.println("{\"level\":\"INFO\",\"message\":\"migrated\",\"applied\":" + r.migrationsExecuted
                    + ",\"schemaVersion\":\"" + flyway.info().current().getVersion() + "\"}");
            return 0;
        } catch (Exception e) {
            System.err.println("{\"level\":\"ERROR\",\"message\":\"migration failed: "
                    + e.getMessage().replace("\"", "'").replace("\n", " ") + "\"}");
            return 1;
        }
    }

    public static String password() throws java.io.IOException {
        String file = System.getenv("DB_PASSWORD_FILE");
        if (file != null && Files.isReadable(Path.of(file))) {
            return Files.readString(Path.of(file)).trim();
        }
        return env("SPRING_DATASOURCE_PASSWORD", "");
    }

    static String env(String k, String d) {
        String v = System.getenv(k);
        return v == null || v.isBlank() ? d : v;
    }
}
