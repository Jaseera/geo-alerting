package dev.geofence.model;

import java.time.Instant;

/** A valid report. Optional fields are null when absent or unusable. */
public record PositionReport(
        String reportId,
        String assetId,
        Instant observedAt,
        double lat,
        double lon,
        String kind,
        Double speedKn,
        Double headingDeg,
        String source) {

    /** Event-time order with a deterministic tie-break, so every instance and every arrival order
     *  agrees on which of two reports with the same observedAt is "newer". */
    public boolean isNewerThan(Instant otherObservedAt, String otherReportId) {
        int c = observedAt.compareTo(otherObservedAt);
        return c > 0 || (c == 0 && compareIds(reportId, otherReportId) > 0);
    }

    /** Code-point order: identical to PostgreSQL's COLLATE "C" on UTF-8, which the SQL guard uses. */
    public static int compareIds(String a, String b) {
        int i = 0, j = 0;
        while (i < a.length() && j < b.length()) {
            int ca = a.codePointAt(i), cb = b.codePointAt(j);
            if (ca != cb) {
                return Integer.compare(ca, cb);
            }
            i += Character.charCount(ca);
            j += Character.charCount(cb);
        }
        return Integer.compare(a.length() - i, b.length() - j);
    }

    public static final java.util.Comparator<PositionReport> EVENT_ORDER =
            java.util.Comparator.comparing(PositionReport::observedAt).thenComparing(PositionReport::reportId, PositionReport::compareIds);
}
