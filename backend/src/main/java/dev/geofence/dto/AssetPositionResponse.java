package dev.geofence.dto;

import dev.geofence.entity.AssetPosition;
import dev.geofence.web.Times;

/** openapi: AssetPosition. */
public record AssetPositionResponse(String assetId, String kind, String reportId, String observedAt, double lat,
                                    double lon, Double speedKn, Double headingDeg, String source) {

    public static AssetPositionResponse from(AssetPosition p) {
        return new AssetPositionResponse(p.getAssetId(), p.getKind(), p.getReportId(), Times.format(p.getObservedAt()),
                p.getLat(), p.getLon(), p.getSpeedKn(), p.getHeadingDeg(), p.getSource());
    }
}
