package dev.geofence.dto;

import dev.geofence.entity.Report;
import dev.geofence.web.Times;

/** openapi: TrackPoint (sourceType since 1.1.0, CR-1). */
public record TrackPointResponse(String reportId, String observedAt, double lat, double lon, String source,
                                 String sourceType) {

    public static TrackPointResponse from(Report r) {
        return new TrackPointResponse(r.getReportId(), Times.format(r.getObservedAt()), r.getLat(), r.getLon(),
                r.getSource(), r.getSourceType());
    }
}
