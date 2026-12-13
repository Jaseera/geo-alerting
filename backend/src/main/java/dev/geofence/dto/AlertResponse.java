package dev.geofence.dto;

import dev.geofence.entity.Alert;
import dev.geofence.web.Times;

/** openapi: Alert. alertId is a string in the contract. */
public record AlertResponse(String alertId, String assetId, String zoneId, String status, String openedAt,
                            String triggerReportId, String triggerObservedAt, String claimedBy, String claimedAt,
                            String resolvedBy, String resolvedAt, String resolutionNote) {

    public static AlertResponse from(Alert a) {
        return new AlertResponse(Long.toString(a.getAlertId()), a.getAssetId(), a.getZoneId(), a.getStatus().name(),
                Times.format(a.getOpenedAt()), a.getTriggerReportId(), Times.format(a.getTriggerObservedAt()),
                a.getClaimedBy(), Times.format(a.getClaimedAt()), a.getResolvedBy(), Times.format(a.getResolvedAt()),
                a.getResolutionNote());
    }
}
