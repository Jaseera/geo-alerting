package dev.geofence.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

/**
 * Table {@code asset_position} (V1): one row per asset, its current position (R2). Moved only by
 * IngestRepository under a row lock, with a SQL guard that never lets it go backwards in event time.
 */
@Entity
@Table(name = "asset_position")
public class AssetPosition {

    @Id
    @Column(name = "asset_id", length = 32)
    private String assetId;

    @Column(name = "report_id", nullable = false, length = 64)
    private String reportId;

    @Column(name = "observed_at", nullable = false)
    private Instant observedAt;

    @Column(name = "lat", nullable = false)
    private double lat;

    @Column(name = "lon", nullable = false)
    private double lon;

    @Column(name = "kind", length = 64)
    private String kind;

    @Column(name = "speed_kn")
    private Double speedKn;

    @Column(name = "heading_deg")
    private Double headingDeg;

    @Column(name = "source", length = 64)
    private String source;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected AssetPosition() {
        // for JPA
    }

    public AssetPosition(String assetId, String reportId, Instant observedAt, double lat, double lon, String kind,
                         Double speedKn, Double headingDeg, String source) {
        this.assetId = assetId;
        this.reportId = reportId;
        this.observedAt = observedAt;
        this.lat = lat;
        this.lon = lon;
        this.kind = kind;
        this.speedKn = speedKn;
        this.headingDeg = headingDeg;
        this.source = source;
    }

    public String getAssetId() { return assetId; }
    public String getReportId() { return reportId; }
    public Instant getObservedAt() { return observedAt; }
    public double getLat() { return lat; }
    public double getLon() { return lon; }
    public String getKind() { return kind; }
    public Double getSpeedKn() { return speedKn; }
    public Double getHeadingDeg() { return headingDeg; }
    public String getSource() { return source; }
    public Instant getUpdatedAt() { return updatedAt; }
}
