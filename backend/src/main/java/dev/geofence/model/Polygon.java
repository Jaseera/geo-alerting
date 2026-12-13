package dev.geofence.model;

import java.util.List;

/**
 * One polygon: an outer ring and zero or more holes, as [lon, lat] pairs.
 * Longitudes are "unwrapped": a polygon that crosses the 180 degree meridian is stored with its
 * negative longitudes shifted by +360, so its edges are continuous (e.g. 179.3 .. 180.6).
 * Callers test a point at lon, lon+360 and lon-360 (see {@link #contains}).
 *
 * Membership is closed: a point on the outer boundary or on a hole boundary is inside the zone.
 * Ring orientation is ignored (even-odd rule), so clockwise outer rings from upstream are harmless.
 */
public final class Polygon {

    private static final double EPS = 1e-12;

    private final double[][] outer;
    private final List<double[][]> holes;
    private final double minLon, maxLon, minLat, maxLat;

    public Polygon(double[][] outer, List<double[][]> holes) {
        if (outer.length < 4) {
            throw new IllegalArgumentException("a ring needs at least 4 positions");
        }
        this.outer = outer;
        this.holes = List.copyOf(holes);
        double a = Double.POSITIVE_INFINITY, b = Double.NEGATIVE_INFINITY;
        double c = Double.POSITIVE_INFINITY, d = Double.NEGATIVE_INFINITY;
        for (double[] p : outer) {
            a = Math.min(a, p[0]);
            b = Math.max(b, p[0]);
            c = Math.min(c, p[1]);
            d = Math.max(d, p[1]);
        }
        minLon = a;
        maxLon = b;
        minLat = c;
        maxLat = d;
    }

    public double[][] outer() {
        return outer;
    }

    public List<double[][]> holes() {
        return holes;
    }

    /** lon in -180..180 as reported; the polygon may be stored unwrapped. */
    public boolean contains(double lon, double lat) {
        return containsUnwrapped(lon, lat) || containsUnwrapped(lon + 360.0, lat) || containsUnwrapped(lon - 360.0, lat);
    }

    private boolean containsUnwrapped(double x, double y) {
        if (x < minLon - EPS || x > maxLon + EPS || y < minLat - EPS || y > maxLat + EPS) {
            return false;
        }
        if (onBoundary(outer, x, y)) {
            return true;
        }
        if (!evenOdd(outer, x, y)) {
            return false;
        }
        for (double[][] hole : holes) {
            if (onBoundary(hole, x, y)) {
                return true;            // the hole's edge belongs to the zone
            }
            if (evenOdd(hole, x, y)) {
                return false;
            }
        }
        return true;
    }

    /** Ray casting towards +x. Rings are closed (first == last). */
    static boolean evenOdd(double[][] ring, double x, double y) {
        boolean inside = false;
        for (int i = 0, j = ring.length - 1; i < ring.length; j = i++) {
            double xi = ring[i][0], yi = ring[i][1], xj = ring[j][0], yj = ring[j][1];
            if ((yi > y) != (yj > y)) {
                double xCross = (xj - xi) * (y - yi) / (yj - yi) + xi;
                if (x < xCross) {
                    inside = !inside;
                }
            }
        }
        return inside;
    }

    static boolean onBoundary(double[][] ring, double x, double y) {
        for (int i = 0; i < ring.length - 1; i++) {
            double x1 = ring[i][0], y1 = ring[i][1], x2 = ring[i + 1][0], y2 = ring[i + 1][1];
            double cross = (x2 - x1) * (y - y1) - (y2 - y1) * (x - x1);
            if (Math.abs(cross) > EPS * Math.max(1.0, Math.hypot(x2 - x1, y2 - y1))) {
                continue;
            }
            if (x >= Math.min(x1, x2) - EPS && x <= Math.max(x1, x2) + EPS
                    && y >= Math.min(y1, y2) - EPS && y <= Math.max(y1, y2) + EPS) {
                return true;
            }
        }
        return false;
    }
}
