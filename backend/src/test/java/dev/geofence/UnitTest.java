package dev.geofence;

import dev.geofence.config.AppProperties;
import dev.geofence.config.ZoneLoader;
import dev.geofence.entity.Alert;
import dev.geofence.model.AlertStatus;
import dev.geofence.model.ParsedLine;
import dev.geofence.model.RejectionCode;
import dev.geofence.model.ZoneIndex;
import dev.geofence.security.Principal;
import dev.geofence.security.Role;
import dev.geofence.service.AlertCommands;
import dev.geofence.service.ReportParser;
import dev.geofence.web.ProblemCode;
import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class UnitTest {

    static final AppProperties PROPS = new AppProperties("x", "x", Duration.ofHours(1),
            new AppProperties.Ingest(1000, 5_000_000, Duration.ofMinutes(5), "2000-01-01T00:00:00Z", true, 3),
            new AppProperties.Live(Duration.ofMillis(500), Duration.ofSeconds(3), Duration.ofSeconds(10), 10, 10));
    static final ReportParser P = new ReportParser(Clock.fixed(Instant.parse("2026-12-01T00:00:00Z"), ZoneOffset.UTC), PROPS);

    static String line(String ts, String lat) {
        return "{\"reportId\":\"r\",\"assetId\":\"AST-1\",\"observedAt\":\"" + ts + "\",\"lat\":" + lat + ",\"lon\":170}";
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "2026-11-02T06:00:05.120Z|35|VALID",
            "2026-11-02T06:00:05Z|35|VALID",
            "2026-11-02T10:04:58.948+04:00|35|VALID",
            "2026-11-02T06:00:05.120|35|INVALID_TIMESTAMP",
            "11/02/2026 06:00:05|35|INVALID_TIMESTAMP",
            "1970-01-01T00:00:00.000Z|35|INVALID_TIMESTAMP",
            "2031-01-01T00:00:00.000Z|35|INVALID_TIMESTAMP",
            "2026-11-02T06:00:05Z|\"35\"|INVALID_COORDINATE",
            "2026-11-02T06:00:05Z|-345.2|INVALID_COORDINATE",
            "2026-11-02T06:00:05Z|true|INVALID_COORDINATE",
            "2026-11-02T06:00:05Z|null|MISSING_FIELD"})
    void parser(String ts, String lat, String expected) {
        ParsedLine r = P.parse(1, line(ts, lat));
        assertThat(r instanceof ParsedLine.Valid ? "VALID" : ((ParsedLine.Rejected) r).code().name()).isEqualTo(expected);
    }

    @Test
    void parserEdgeCases() {
        assertThat(code("\"heartbeat\"")).isEqualTo(RejectionCode.MALFORMED_JSON);
        assertThat(code("{\"reportId\":\"a\"}{}")).isEqualTo(RejectionCode.MALFORMED_JSON);
        assertThat(code("{\"reportId\":\"\",\"assetId\":\"AST-1\",\"observedAt\":\"2026-11-02T06:00:05Z\",\"lat\":1,\"lon\":1}")).isEqualTo(RejectionCode.MISSING_FIELD);
        assertThat(code("{\"reportId\":\"a\",\"assetId\":\" AST-1\",\"observedAt\":\"2026-11-02T06:00:05Z\",\"lat\":1,\"lon\":1}")).isEqualTo(RejectionCode.INVALID_FIELD);
        assertThat(code("{\"reportId\":\"" + "x".repeat(65) + "\",\"assetId\":\"AST-1\",\"observedAt\":\"2026-11-02T06:00:05Z\",\"lat\":1,\"lon\":1}")).isEqualTo(RejectionCode.INVALID_FIELD);
        assertThat(code("{\"reportId\":\"a\",\"assetId\":\"AST-1\",\"observedAt\":\"2026-11-02T06:00:05Z\",\"lat\":0.0,\"lon\":0.0}")).isEqualTo(RejectionCode.INVALID_COORDINATE);
    }

    static RejectionCode code(String raw) {
        return ((ParsedLine.Rejected) P.parse(1, raw)).code();
    }

    @Test
    void zonesFromThePack() throws Exception {
        ZoneIndex z = ZoneLoader.parse(new ObjectMapper().readTree(getClass().getResourceAsStream("/reference/zones.geojson")));
        assertThat(z.zones()).hasSize(12);
        assertThat(z.restrictedAt(34.5, 179.8)).contains("Z-08");      // east of the meridian
        assertThat(z.restrictedAt(34.5, -179.6)).contains("Z-08");     // west of the meridian
        assertThat(z.restrictedAt(34.5, 170.0)).doesNotContain("Z-08"); // not the "358 degree" reading
        assertThat(z.restrictedAt(39.6, 173.2)).doesNotContain("Z-03"); // in the hole
        assertThat(z.restrictedAt(32.6, 174.8)).contains("Z-04", "Z-05"); // overlap raises both
        assertThat(z.restrictedAt(40.8, 169.9)).isEmpty();             // advisory only
        assertThat(z.restrictedAt(33.6, 168.1)).contains("Z-06");      // second part of a MultiPolygon
    }

    static Alert alert(AlertStatus s, String owner, String resolver) {
        return new Alert(1, "A", "Z", s, Instant.EPOCH, "r", Instant.EPOCH, owner, null, resolver, null, null, 1);
    }

    @Test
    void commandTable() {
        Principal op1 = new Principal("op01", Role.OPERATOR), op2 = new Principal("op02", Role.OPERATOR), sup = new Principal("sup01", Role.SUPERVISOR);
        assertThat(AlertCommands.claim(alert(AlertStatus.OPEN, null, null), op1).kind()).isEqualTo(AlertCommands.Kind.APPLY);
        assertThat(AlertCommands.claim(alert(AlertStatus.CLAIMED, "op01", null), op1).kind()).isEqualTo(AlertCommands.Kind.NOOP);
        assertThat(AlertCommands.claim(alert(AlertStatus.CLAIMED, "op01", null), sup).refusal()).isEqualTo(ProblemCode.ALERT_ALREADY_CLAIMED);
        assertThat(AlertCommands.claim(alert(AlertStatus.RESOLVED, "op01", "op01"), op1).refusal()).isEqualTo(ProblemCode.INVALID_STATE);
        assertThat(AlertCommands.release(alert(AlertStatus.CLAIMED, "op01", null), op2).refusal()).isEqualTo(ProblemCode.NOT_ALERT_OWNER);
        assertThat(AlertCommands.release(alert(AlertStatus.CLAIMED, "op01", null), sup).kind()).isEqualTo(AlertCommands.Kind.APPLY);
        assertThat(AlertCommands.release(alert(AlertStatus.OPEN, null, null), op1).refusal()).isEqualTo(ProblemCode.INVALID_STATE);
        assertThat(AlertCommands.resolve(alert(AlertStatus.OPEN, null, null), op1).refusal()).isEqualTo(ProblemCode.INVALID_STATE);
        assertThat(AlertCommands.resolve(alert(AlertStatus.RESOLVED, "op01", "op01"), op1).kind()).isEqualTo(AlertCommands.Kind.NOOP);
        assertThat(AlertCommands.resolve(alert(AlertStatus.RESOLVED, "op01", "sup01"), op1).refusal()).isEqualTo(ProblemCode.INVALID_STATE);
        assertThat(AlertCommands.resolve(alert(AlertStatus.CLAIMED, "op01", null), sup).kind()).isEqualTo(AlertCommands.Kind.APPLY);
    }

    /** The live stream and the REST API must give the console the same alert fields; the stream adds
     *  version. Nullable contract fields are present as null, never omitted. */
    @Test
    void alertJsonShapeMatchesContract() throws Exception {
        ObjectMapper m = new ObjectMapper().setSerializationInclusion(com.fasterxml.jackson.annotation.JsonInclude.Include.ALWAYS);
        Alert a = new Alert(7, "AST-1", "Z-01", AlertStatus.OPEN, Instant.parse("2026-11-02T06:00:05.120Z"), "r1",
                Instant.parse("2026-11-02T06:00:05Z"), null, null, null, null, null, 3);
        var rest = m.readTree(m.writeValueAsString(dev.geofence.dto.AlertResponse.from(a)));
        var live = m.readTree(m.writeValueAsString(dev.geofence.dto.LiveAlertEvent.from(a)));
        assertThat(rest.path("alertId").textValue()).isEqualTo("7");
        assertThat(rest.path("openedAt").textValue()).isEqualTo("2026-11-02T06:00:05.120Z");
        assertThat(rest.has("claimedBy") && rest.get("claimedBy").isNull()).isTrue();
        assertThat(rest.has("version")).isFalse();
        assertThat(live.path("version").intValue()).isEqualTo(3);
        ((com.fasterxml.jackson.databind.node.ObjectNode) live).remove("version");
        assertThat(live).isEqualTo(rest);
    }
}
