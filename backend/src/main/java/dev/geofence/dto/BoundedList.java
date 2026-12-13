package dev.geofence.dto;

import java.util.List;

/** A list cut at its limit. truncated is true when more rows matched than were returned. */
public record BoundedList<T>(List<T> items, boolean truncated) {
}
