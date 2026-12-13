package dev.geofence.config;

import java.time.Duration;
import java.time.Instant;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Every environment-specific value comes from the environment or a mounted file (house convention).
 * Defaults here are safe values, never secrets.
 */
@ConfigurationProperties(prefix = "app")
public record AppProperties(
        @DefaultValue("/run/secrets/users.json") String usersFile,
        @DefaultValue("classpath:reference/zones.geojson") String zonesFile,
        @DefaultValue("PT8H") Duration tokenTtl,
        @DefaultValue Ingest ingest,
        @DefaultValue Live live) {

    public record Ingest(
            @DefaultValue("1000") int maxLines,
            @DefaultValue("5242880") int maxBytes,
            /* A report cannot be measured in the future. Allows for clock skew between sensor and server. */
            @DefaultValue("PT5M") Duration maxFutureSkew,
            /* Sentinel timestamps such as 1970-01-01T00:00:00Z are rejected (see README, data findings). */
            @DefaultValue("2000-01-01T00:00:00Z") String minObservedAt,
            /* lat=0, lon=0 exactly is the "no fix" sentinel of the upstream receivers (data findings). */
            @DefaultValue("true") boolean rejectNullIsland,
            @DefaultValue("5") int deadlockRetries) {

        public Instant minObservedAtInstant() {
            return Instant.parse(minObservedAt);
        }
    }

    public record Live(
            @DefaultValue("PT0.5S") Duration pollInterval,
            /* Re-read window behind the watermark: covers transactions that commit after the poll. */
            @DefaultValue("PT3S") Duration pollOverlap,
            @DefaultValue("PT10S") Duration heartbeat,
            @DefaultValue("200") int maxClients,
            @DefaultValue("256") int clientQueue) {
    }
}
