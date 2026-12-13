package dev.geofence.dto;

import java.util.List;

/** {"items": [...]}: a list that is bounded by construction (one alert audit trail, twelve zones). */
public record ItemList<T>(List<T> items) {
}
