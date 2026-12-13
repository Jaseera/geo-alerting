package dev.geofence.service;

import dev.geofence.dto.ZoneOccupancyResponse;
import dev.geofence.model.Zone;
import dev.geofence.model.ZoneIndex;
import dev.geofence.repository.AssetRepository;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Which assets are inside which zone right now: the non-map view of the map (WCAG requirement). */
@Service
public class OccupancyService {

    private final ZoneIndex zones;
    private final AssetRepository assets;

    public OccupancyService(ZoneIndex zones, AssetRepository assets) {
        this.zones = zones;
        this.assets = assets;
    }

    @Transactional(readOnly = true)
    public List<ZoneOccupancyResponse> occupancy() {
        List<String> ids = new ArrayList<>();
        List<double[]> pos = assets.allPositions(ids);
        Map<String, List<String>> inside = new TreeMap<>();
        zones.zones().forEach(z -> inside.put(z.zoneId(), new ArrayList<>()));
        for (int i = 0; i < ids.size(); i++) {
            for (String zid : zones.allAt(pos.get(i)[0], pos.get(i)[1])) {
                inside.get(zid).add(ids.get(i));
            }
        }
        List<ZoneOccupancyResponse> items = new ArrayList<>();
        for (Zone z : zones.zones()) {
            items.add(new ZoneOccupancyResponse(z.zoneId(), z.name(), z.zoneClass().name(), inside.get(z.zoneId())));
        }
        return items;
    }
}
