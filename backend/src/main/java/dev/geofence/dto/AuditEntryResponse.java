package dev.geofence.dto;

import dev.geofence.entity.AlertAudit;
import dev.geofence.web.Times;

/** openapi: AuditEntry. */
public record AuditEntryResponse(String at, String actor, String action, String fromStatus, String toStatus) {

    public static AuditEntryResponse from(AlertAudit a) {
        return new AuditEntryResponse(Times.format(a.getAt()), a.getActor(), a.getAction(), a.getFromStatus(),
                a.getToStatus());
    }
}
