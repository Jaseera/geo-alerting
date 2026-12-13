package dev.geofence.model;

/** The verdict on one non-empty line of a batch. */
public sealed interface ParsedLine {

    int line();

    String raw();

    record Valid(int line, String raw, PositionReport report) implements ParsedLine {
    }

    record Rejected(int line, String raw, RejectionCode code, String detail) implements ParsedLine {
    }
}
