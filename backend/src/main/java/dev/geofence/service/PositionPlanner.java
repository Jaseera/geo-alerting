package dev.geofence.service;

import dev.geofence.model.PositionReport;
import dev.geofence.model.ZoneIndex;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * Pure decision logic for R2 and the alert rule, applied to the reports of ONE asset that were
 * accepted in this transaction, given the asset's current position read under a row lock.
 *
 * The accepted reports are applied in event-time order, as if they had arrived one by one:
 * <ul>
 *   <li>a report that is not newer than the running current position is late: track only;</li>
 *   <li>a newer report becomes the current position; for every RESTRICTED zone that contains the
 *       new position but not the previous one (or there was no previous one), an entry is recorded.</li>
 * </ul>
 * Applying them one by one (not just the newest) matters when a batch holds several reports of one
 * asset: outside -> inside -> outside is an entry, and collapsing to the newest would lose it.
 * Only reported positions count; nothing is interpolated.
 */
public final class PositionPlanner {

    public record Current(String reportId, Instant observedAt, double lat, double lon) {
    }

    public record Entry(String assetId, String zoneId, PositionReport trigger) {
    }

    /** newPosition is null when no accepted report moved the current position. */
    public record Plan(PositionReport newPosition, List<Entry> entries, int late) {
    }

    private final ZoneIndex zones;

    public PositionPlanner(ZoneIndex zones) {
        this.zones = zones;
    }

    public Plan plan(Current current, List<PositionReport> accepted) {
        List<PositionReport> ordered = new ArrayList<>(accepted);
        ordered.sort(PositionReport.EVENT_ORDER);

        String curId = current == null ? null : current.reportId();
        Instant curAt = current == null ? null : current.observedAt();
        Set<String> curZones = current == null ? Set.of() : zones.restrictedAt(current.lat(), current.lon());

        PositionReport moved = null;
        List<Entry> entries = new ArrayList<>();
        int late = 0;
        for (PositionReport r : ordered) {
            if (curAt != null && !r.isNewerThan(curAt, curId)) {
                late++;
                continue;
            }
            TreeSet<String> now = zones.restrictedAt(r.lat(), r.lon());
            for (String zoneId : now) {
                if (!curZones.contains(zoneId)) {
                    entries.add(new Entry(r.assetId(), zoneId, r));
                }
            }
            curId = r.reportId();
            curAt = r.observedAt();
            curZones = now;
            moved = r;
        }
        return new Plan(moved, entries, late);
    }
}
