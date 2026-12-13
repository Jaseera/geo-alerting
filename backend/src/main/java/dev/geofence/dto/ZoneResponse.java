package dev.geofence.dto;

import java.util.List;

/** A zone for the map: polygons as parts, each a list of rings of [lon, lat] pairs (outer ring first). */
public record ZoneResponse(String zoneId, String name, String zoneClass, List<List<double[][]>> polygons) {
}
