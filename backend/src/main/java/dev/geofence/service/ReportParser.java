package dev.geofence.service;

import dev.geofence.config.AppProperties;
import dev.geofence.model.ParsedLine;
import dev.geofence.model.PositionReport;
import dev.geofence.model.RejectionCode;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * Judges one line on its own (R6): a line can only ever produce its own verdict; it can never throw
 * out of here and take the rest of the batch with it.
 *
 * Check order, first failure wins: whole line, required fields, coordinates, timestamp, identifiers.
 */
@Component
public class ReportParser {

    static final Pattern ASSET_ID = Pattern.compile("^[A-Z0-9][A-Z0-9-]{2,31}$");
    private static final String[] REQUIRED = {"reportId", "assetId", "observedAt", "lat", "lon"};
    private static final int MAX_OPTIONAL_TEXT = 64;

    /** Strict: exactly one JSON value per line, no duplicate keys, no NaN/Infinity literals. */
    private final ObjectMapper json = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .disable(JsonParser.Feature.ALLOW_COMMENTS)
            .build();

    private final Clock clock;
    private final AppProperties.Ingest rules;

    public ReportParser(Clock clock, AppProperties props) {
        this.clock = clock;
        this.rules = props.ingest();
    }

    public ParsedLine parse(int lineNo, String raw) {
        try {
            return judge(lineNo, raw);
        } catch (RuntimeException e) {
            // Defensive: an unforeseen input must still end as a rejection of this line only.
            return new ParsedLine.Rejected(lineNo, raw, RejectionCode.MALFORMED_JSON, "line could not be read");
        }
    }

    private ParsedLine judge(int n, String raw) {
        JsonNode o;
        try {
            o = json.readTree(raw);
        } catch (Exception e) {
            return reject(n, raw, RejectionCode.MALFORMED_JSON, "line is not valid JSON");
        }
        if (o == null || !o.isObject()) {
            return reject(n, raw, RejectionCode.MALFORMED_JSON, "line is not a JSON object");
        }

        for (String f : REQUIRED) {
            JsonNode v = o.get(f);
            if (v == null || v.isNull() || (v.isTextual() && v.textValue().isEmpty())) {
                return reject(n, raw, RejectionCode.MISSING_FIELD, f + " is missing, null or empty");
            }
        }

        JsonNode lat = o.get("lat");
        JsonNode lon = o.get("lon");
        if (!lat.isNumber() || !lon.isNumber()) {
            return reject(n, raw, RejectionCode.INVALID_COORDINATE, "lat and lon must be JSON numbers");
        }
        double la = lat.doubleValue();
        double lo = lon.doubleValue();
        if (!(la >= -90 && la <= 90) || !(lo >= -180 && lo <= 180)) {   // also false for NaN/Infinity
            return reject(n, raw, RejectionCode.INVALID_COORDINATE, "lat must be in -90..90 and lon in -180..180");
        }
        if (rules.rejectNullIsland() && la == 0.0 && lo == 0.0) {
            return reject(n, raw, RejectionCode.INVALID_COORDINATE, "0,0 is the receivers' no-fix sentinel");
        }

        JsonNode ts = o.get("observedAt");
        if (!ts.isTextual()) {
            return reject(n, raw, RejectionCode.INVALID_TIMESTAMP, "observedAt must be an ISO-8601 string");
        }
        Instant observedAt;
        try {
            // Requires an offset (Z or +hh:mm): a local time without offset is not an instant.
            observedAt = OffsetDateTime.parse(ts.textValue(), DateTimeFormatter.ISO_OFFSET_DATE_TIME).toInstant();
        } catch (DateTimeParseException e) {
            return reject(n, raw, RejectionCode.INVALID_TIMESTAMP, "observedAt is not an ISO-8601 instant with offset");
        }
        if (observedAt.isAfter(clock.instant().plus(rules.maxFutureSkew()))) {
            return reject(n, raw, RejectionCode.INVALID_TIMESTAMP, "observedAt is in the future");
        }
        if (observedAt.isBefore(rules.minObservedAtInstant())) {
            return reject(n, raw, RejectionCode.INVALID_TIMESTAMP, "observedAt is before " + rules.minObservedAt());
        }

        JsonNode rid = o.get("reportId");
        JsonNode aid = o.get("assetId");
        if (!aid.isTextual() || !ASSET_ID.matcher(aid.textValue()).matches()) {
            return reject(n, raw, RejectionCode.INVALID_FIELD, "assetId must match ^[A-Z0-9][A-Z0-9-]{2,31}$");
        }
        if (!rid.isTextual()) {
            return reject(n, raw, RejectionCode.INVALID_FIELD, "reportId must be a string");
        }
        String reportId = rid.textValue();
        if (reportId.codePointCount(0, reportId.length()) > 64) {
            return reject(n, raw, RejectionCode.INVALID_FIELD, "reportId is longer than 64 characters");
        }
        if (!storable(reportId)) {
            // A NUL or an unpaired surrogate cannot be stored in PostgreSQL text and would fail the
            // whole INSERT; it must be stopped here, on its own line.
            return reject(n, raw, RejectionCode.INVALID_FIELD, "reportId contains characters that cannot be stored");
        }

        return new ParsedLine.Valid(n, raw, new PositionReport(
                reportId, aid.textValue(), observedAt, la, lo,
                optionalText(o.get("kind")), optionalNumber(o.get("speedKn")), optionalNumber(o.get("headingDeg")),
                optionalText(o.get("source"))));
    }

    private static ParsedLine reject(int n, String raw, RejectionCode code, String detail) {
        return new ParsedLine.Rejected(n, raw, code, detail);
    }

    /** Optional fields have no rule in the brief: a wrong type is dropped (stored as null), not rejected. */
    private static String optionalText(JsonNode v) {
        if (v == null || !v.isTextual()) {
            return null;
        }
        String s = v.textValue();
        return s.isEmpty() || s.length() > MAX_OPTIONAL_TEXT || !storable(s) ? null : s;
    }

    private static Double optionalNumber(JsonNode v) {
        if (v == null || !v.isNumber()) {
            return null;
        }
        double d = v.doubleValue();
        return Double.isFinite(d) ? d : null;
    }

    static boolean storable(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\u0000') {
                return false;
            }
            if (Character.isHighSurrogate(c)) {
                if (i + 1 >= s.length() || !Character.isLowSurrogate(s.charAt(i + 1))) {
                    return false;
                }
                i++;
            } else if (Character.isLowSurrogate(c)) {
                return false;
            }
        }
        return true;
    }
}
