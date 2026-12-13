package dev.geofence.model;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.TreeSet;

/**
 * Immutable set of zones. Twelve zones, a few vertices each: a linear scan with a bounding-box
 * pre-check costs well under a microsecond per point, so no spatial index or PostGIS is needed
 * (and the design stays portable to MariaDB/MySQL).
 */
public final class ZoneIndex {

    private final List<Zone> zones;

    public ZoneIndex(List<Zone> zones) {
        List<Zone> sorted = new ArrayList<>(zones);
        sorted.sort(Comparator.comparing(Zone::zoneId));
        this.zones = List.copyOf(sorted);
    }

    public List<Zone> zones() {
        return zones;
    }

    /** Ids of RESTRICTED zones containing the point, sorted. */
    public TreeSet<String> restrictedAt(double lat, double lon) {
        TreeSet<String> ids = new TreeSet<>();
        for (Zone z : zones) {
            if (z.raisesAlerts() && z.contains(lat, lon)) {
                ids.add(z.zoneId());
            }
        }
        return ids;
    }

    /** Ids of all zones (any class) containing the point, sorted. */
    public TreeSet<String> allAt(double lat, double lon) {
        TreeSet<String> ids = new TreeSet<>();
        for (Zone z : zones) {
            if (z.contains(lat, lon)) {
                ids.add(z.zoneId());
            }
        }
        return ids;
    }
}
