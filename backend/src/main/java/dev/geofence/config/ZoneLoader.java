package dev.geofence.config;

import dev.geofence.model.Polygon;
import dev.geofence.model.Zone;
import dev.geofence.model.ZoneIndex;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;

/**
 * Loads zones.geojson at start-up (reference data, no API). Repairs what upstream gets wrong and
 * says so in the log:
 * <ul>
 *   <li>rings that cross the 180 degree meridian (Z-08) are unwrapped instead of being read as a
 *       polygon that spans 358 degrees of longitude;</li>
 *   <li>unclosed rings are closed;</li>
 *   <li>clockwise outer rings (Z-02, against RFC 7946) are accepted: the even-odd test ignores winding.</li>
 * </ul>
 * Anything we cannot interpret (unknown class, duplicate id, bad geometry) stops the start-up: an
 * alerting system must not run with a silently missing restricted zone.
 */
@Configuration
public class ZoneLoader {

    private static final Logger log = LoggerFactory.getLogger(ZoneLoader.class);

    @Bean
    public ZoneIndex zoneIndex(AppProperties props, ResourceLoader resources, ObjectMapper mapper) throws IOException {
        Resource r = resources.getResource(props.zonesFile().startsWith("classpath:") ? props.zonesFile()
                : "file:" + props.zonesFile());
        try (InputStream in = r.getInputStream()) {
            ZoneIndex index = parse(mapper.readTree(in));
            log.info("Loaded {} zones", index.zones().size());
            return index;
        }
    }

    public static ZoneIndex parse(JsonNode root) {
        List<Zone> zones = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        for (JsonNode f : root.path("features")) {
            JsonNode props = f.path("properties");
            String id = props.path("zoneId").asText(f.path("id").asText(""));
            if (id.isBlank() || !ids.add(id)) {
                throw new IllegalStateException("Zone without id or with a duplicate id: '" + id + "'");
            }
            Zone.ZoneClass cls = Zone.ZoneClass.valueOf(props.path("class").asText(""));
            String name = props.path("name").asText(id);
            JsonNode g = f.path("geometry");
            List<Polygon> parts = new ArrayList<>();
            switch (g.path("type").asText()) {
                case "Polygon" -> parts.add(polygon(id, g.path("coordinates")));
                case "MultiPolygon" -> g.path("coordinates").forEach(p -> parts.add(polygon(id, p)));
                default -> throw new IllegalStateException("Zone " + id + ": unsupported geometry " + g.path("type"));
            }
            zones.add(new Zone(id, name, cls, parts));
        }
        return new ZoneIndex(zones);
    }

    private static Polygon polygon(String id, JsonNode rings) {
        List<double[][]> parsed = new ArrayList<>();
        for (JsonNode ring : rings) {
            parsed.add(ring(id, ring));
        }
        if (parsed.isEmpty()) {
            throw new IllegalStateException("Zone " + id + ": polygon without rings");
        }
        boolean crosses = parsed.stream().anyMatch(ZoneLoader::crossesAntimeridian);
        if (crosses) {
            log.warn("Zone {} crosses the 180 degree meridian; longitudes unwrapped", id);
            parsed = parsed.stream().map(ZoneLoader::unwrap).toList();
        }
        if (signedArea(parsed.get(0)) < 0) {
            log.warn("Zone {} has a clockwise outer ring (RFC 7946 expects counter-clockwise); accepted", id);
        }
        return new Polygon(parsed.get(0), parsed.subList(1, parsed.size()));
    }

    private static double[][] ring(String id, JsonNode ring) {
        List<double[]> pts = new ArrayList<>();
        for (JsonNode pos : ring) {
            double lon = pos.path(0).asDouble(Double.NaN);
            double lat = pos.path(1).asDouble(Double.NaN);
            if (Double.isNaN(lon) || Double.isNaN(lat) || lat < -90 || lat > 90 || lon < -180 || lon > 180) {
                throw new IllegalStateException("Zone " + id + ": invalid position " + pos);
            }
            pts.add(new double[] {lon, lat});
        }
        if (pts.size() >= 3 && !java.util.Arrays.equals(pts.get(0), pts.get(pts.size() - 1))) {
            log.warn("Zone {} has an unclosed ring; closed it", id);
            pts.add(pts.get(0).clone());
        }
        if (pts.size() < 4) {
            throw new IllegalStateException("Zone " + id + ": ring with fewer than 4 positions");
        }
        return pts.toArray(new double[0][]);
    }

    /** An edge longer than 180 degrees of longitude is taken to go the short way, across 180. */
    static boolean crossesAntimeridian(double[][] ring) {
        for (int i = 0; i < ring.length - 1; i++) {
            if (Math.abs(ring[i + 1][0] - ring[i][0]) > 180.0) {
                return true;
            }
        }
        return false;
    }

    static double[][] unwrap(double[][] ring) {
        double[][] out = new double[ring.length][];
        for (int i = 0; i < ring.length; i++) {
            out[i] = new double[] {ring[i][0] < 0 ? ring[i][0] + 360.0 : ring[i][0], ring[i][1]};
        }
        return out;
    }

    static double signedArea(double[][] ring) {
        double a = 0;
        for (int i = 0; i < ring.length - 1; i++) {
            a += ring[i][0] * ring[i + 1][1] - ring[i + 1][0] * ring[i][1];
        }
        return a / 2;
    }
}
