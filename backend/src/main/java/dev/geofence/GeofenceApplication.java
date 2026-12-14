package dev.geofence;

import dev.geofence.tools.BackfillMain;
import dev.geofence.tools.MigrateMain;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * One image, two modes:
 * <ul>
 *   <li>{@code server} (default): the HTTP API. It never changes the schema.</li>
 *   <li>{@code migrate}: applies Flyway migrations up to APP_MIGRATE_TARGET and exits. Run as a
 *       one-shot container so that schema steps are explicit operator actions (see docs/CR-1.md).</li>
 * </ul>
 */
@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
public class GeofenceApplication {

    public static void main(String[] args) {
        String mode = System.getenv().getOrDefault("APP_MODE", "server");
        switch (mode) {
            case "migrate" -> System.exit(MigrateMain.run());
            case "backfill" -> System.exit(dev.geofence.tools.BackfillMain.run());
            case "server" -> SpringApplication.run(GeofenceApplication.class, args);
            default -> {
                System.err.println("Unknown APP_MODE '" + mode + "'. Use server, migrate or backfill.");
                System.exit(2);
            }
        }
    }
}
