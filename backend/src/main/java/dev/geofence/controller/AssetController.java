package dev.geofence.controller;

import dev.geofence.dto.AssetPositionResponse;
import dev.geofence.dto.BoundedList;
import dev.geofence.dto.TrackPointResponse;
import dev.geofence.entity.AssetPosition;
import dev.geofence.entity.Report;
import dev.geofence.security.Auth;
import dev.geofence.security.Role;
import dev.geofence.service.AssetService;
import dev.geofence.web.ApiException;
import dev.geofence.web.Limits;
import dev.geofence.web.ProblemCode;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class AssetController {

    private final AssetService service;

    public AssetController(AssetService service) {
        this.service = service;
    }

    @GetMapping("/api/v1/assets")
    public BoundedList<AssetPositionResponse> inBox(HttpServletRequest req, @RequestParam(required = false) String bbox,
                                                    @RequestParam(required = false) String limit) {
        Auth.require(req, Role.OPERATOR, Role.SUPERVISOR);
        int n = Limits.parse(limit, 1000, 5000);
        double[] b = parseBbox(bbox);
        List<AssetPosition> rows = service.inBox(b, n + 1);
        boolean truncated = rows.size() > n;
        return new BoundedList<>((truncated ? rows.subList(0, n) : rows).stream().map(AssetPositionResponse::from).toList(),
                truncated);
    }

    @GetMapping("/api/v1/assets/{assetId}")
    public AssetPositionResponse one(HttpServletRequest req, @PathVariable String assetId) {
        Auth.require(req, Role.OPERATOR, Role.SUPERVISOR);
        return AssetPositionResponse.from(service.one(assetId));
    }

    @GetMapping("/api/v1/assets/{assetId}/track")
    public BoundedList<TrackPointResponse> track(HttpServletRequest req, @PathVariable String assetId,
                                     @RequestParam(required = false) String from,
                                     @RequestParam(required = false) String to,
                                     @RequestParam(required = false) String limit,
                                     @RequestParam(required = false) String sourceType) {
        Auth.require(req, Role.OPERATOR, Role.SUPERVISOR);
        int n = Limits.parse(limit, 500, 5000);
        if (sourceType != null && !java.util.Set.of("SATELLITE", "GROUND", "MOBILE", "UNKNOWN").contains(sourceType)) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "sourceType must be SATELLITE, GROUND, MOBILE or UNKNOWN");
        }
        List<Report> rows = service.track(assetId, instant("from", from), instant("to", to), sourceType, n + 1);
        boolean truncated = rows.size() > n;
        return new BoundedList<>((truncated ? rows.subList(0, n) : rows).stream().map(TrackPointResponse::from).toList(),
                truncated);
    }

    static Instant instant(String name, String v) {
        if (v == null) {
            return null;
        }
        try {
            return OffsetDateTime.parse(v).toInstant();
        } catch (DateTimeParseException e) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, name + " must be an ISO-8601 instant");
        }
    }

    static double[] parseBbox(String bbox) {
        if (bbox == null) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "bbox is required: minLon,minLat,maxLon,maxLat");
        }
        String[] p = bbox.split(",", -1);
        if (p.length != 4) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "bbox must have 4 numbers");
        }
        double[] b = new double[4];
        try {
            for (int i = 0; i < 4; i++) {
                b[i] = Double.parseDouble(p[i].trim());
            }
        } catch (NumberFormatException e) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "bbox must have 4 numbers");
        }
        boolean ok = b[0] >= -180 && b[0] <= 180 && b[2] >= -180 && b[2] <= 180
                && b[1] >= -90 && b[1] <= 90 && b[3] >= -90 && b[3] <= 90 && b[1] <= b[3];
        if (!ok) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "bbox out of range or minLat > maxLat");
        }
        return b;
    }
}
