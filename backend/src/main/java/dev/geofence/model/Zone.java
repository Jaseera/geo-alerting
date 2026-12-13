package dev.geofence.model;

import java.util.List;

/** A zone may have several parts (MultiPolygon). It contains a point when any part does. */
public record Zone(String zoneId, String name, ZoneClass zoneClass, List<Polygon> parts) {

    public enum ZoneClass { RESTRICTED, ADVISORY }

    public Zone {
        parts = List.copyOf(parts);
    }

    public boolean contains(double lat, double lon) {
        for (Polygon p : parts) {
            if (p.contains(lon, lat)) {
                return true;
            }
        }
        return false;
    }

    public boolean raisesAlerts() {
        return zoneClass == ZoneClass.RESTRICTED;
    }
}
