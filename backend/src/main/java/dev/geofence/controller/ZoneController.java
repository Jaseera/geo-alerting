package dev.geofence.controller;

import dev.geofence.dto.ItemList;
import dev.geofence.dto.ZoneOccupancyResponse;
import dev.geofence.dto.ZoneResponse;
import dev.geofence.model.Polygon;
import dev.geofence.model.Zone;
import dev.geofence.model.ZoneIndex;
import dev.geofence.security.Auth;
import dev.geofence.security.Role;
import dev.geofence.service.OccupancyService;
import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** Extra endpoints for the console: zone geometry (served locally, no file fetch) and the
 *  non-map view of which assets are inside which zone (WCAG requirement). */
@RestController
public class ZoneController {

    private final ZoneIndex zones;
    private final OccupancyService occupancy;

    public ZoneController(ZoneIndex zones, OccupancyService occupancy) {
        this.zones = zones;
        this.occupancy = occupancy;
    }

    @GetMapping("/api/v1/zones")
    public ItemList<ZoneResponse> zones(HttpServletRequest req) {
        Auth.require(req, Role.OPERATOR, Role.SUPERVISOR);
        List<ZoneResponse> out = new ArrayList<>();
        for (Zone z : zones.zones()) {
            out.add(new ZoneResponse(z.zoneId(), z.name(), z.zoneClass().name(), partsOf(z)));
        }
        return new ItemList<>(out);
    }

    private static List<List<double[][]>> partsOf(Zone z) {
        List<List<double[][]>> parts = new ArrayList<>();
        for (Polygon p : z.parts()) {
            List<double[][]> rings = new ArrayList<>();
            rings.add(p.outer());
            rings.addAll(p.holes());
            parts.add(rings);
        }
        return parts;
    }

    @GetMapping("/api/v1/zones/occupancy")
    public ItemList<ZoneOccupancyResponse> occupancy(HttpServletRequest req) {
        Auth.require(req, Role.OPERATOR, Role.SUPERVISOR);
        return new ItemList<>(occupancy.occupancy());
    }
}
