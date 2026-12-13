package dev.geofence.dto;

import java.util.List;

/** A page of rejected lines. Pass nextAfter as ?after= for the next page; null on the last page. */
public record RejectionPage(List<RejectionResponse> items, Long nextAfter) {
}
