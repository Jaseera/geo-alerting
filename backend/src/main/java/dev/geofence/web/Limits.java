package dev.geofence.web;


/** "A limit outside 1..max is refused with 400 VALIDATION_FAILED." Every list is bounded. */
public final class Limits {
    private Limits() {
    }

    public static int parse(String raw, int dflt, int max) {
        if (raw == null) {
            return dflt;
        }
        try {
            int v = Integer.parseInt(raw);
            if (v >= 1 && v <= max) {
                return v;
            }
        } catch (NumberFormatException ignored) {
            // fall through
        }
        throw new ApiException(ProblemCode.VALIDATION_FAILED, "limit must be an integer from 1 to " + max);
    }
}
