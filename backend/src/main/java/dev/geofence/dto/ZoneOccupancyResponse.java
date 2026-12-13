package dev.geofence.dto;

import java.util.List;

/** Which assets are inside a zone right now: the non-map view required for accessibility. */
public record ZoneOccupancyResponse(String zoneId, String name, String zoneClass, List<String> assetIds) {
}
