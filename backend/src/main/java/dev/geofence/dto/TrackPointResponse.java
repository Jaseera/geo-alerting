package dev.geofence.dto;

import dev.geofence.entity.Report;
import dev.geofence.web.Times;

/** openapi: TrackPoint. */
public record TrackPointResponse(String reportId, String observedAt, double lat, double lon, String source) {

    public static TrackPointResponse from(Report r) {
        return new TrackPointResponse(r.getReportId(), Times.format(r.getObservedAt()), r.getLat(), r.getLon(),
                r.getSource());
    }
}
