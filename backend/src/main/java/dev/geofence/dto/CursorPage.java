package dev.geofence.dto;

import java.util.List;

/** A page of a cursor-paged list. nextCursor is null on the last page. */
public record CursorPage<T>(List<T> items, String nextCursor) {
}
