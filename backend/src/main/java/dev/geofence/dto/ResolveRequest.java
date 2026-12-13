package dev.geofence.dto;

/** POST /api/v1/alerts/{alertId}/resolve body. The note is checked in AlertService (1 to 500 characters). */
public record ResolveRequest(String note) {
}
