package dev.geofence.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import org.hibernate.annotations.Immutable;

/**
 * Table {@code report} (V1, source_type since V3/CR-1): the track of every asset. The primary key
 * on report_id is what makes a re-delivered report a duplicate (R1). Rows are inserted in bulk by
 * IngestRepository ({@code INSERT ... ON CONFLICT DO NOTHING}) and never changed afterwards.
 */
@Entity
@Immutable
@Table(name = "report")
public class Report {

    @Id
    @Column(name = "report_id", length = 64)
    private String reportId;

    @Column(name = "asset_id", nullable = false, length = 32)
    private String assetId;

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

    /** CR-1: SATELLITE, GROUND, MOBILE or UNKNOWN, derived from source. */
    @Column(name = "source_type", length = 16)
    private String sourceType;

    @Column(name = "received_at", nullable = false)
    private Instant receivedAt;

    protected Report() {
        // for JPA
    }

    public Report(String reportId, Instant observedAt, double lat, double lon, String source, String sourceType) {
        this.reportId = reportId;
        this.observedAt = observedAt;
        this.lat = lat;
        this.lon = lon;
        this.source = source;
        this.sourceType = sourceType;
    }

    public String getReportId() { return reportId; }
    public String getAssetId() { return assetId; }
    public Instant getObservedAt() { return observedAt; }
    public double getLat() { return lat; }
    public double getLon() { return lon; }
    public String getKind() { return kind; }
    public Double getSpeedKn() { return speedKn; }
    public Double getHeadingDeg() { return headingDeg; }
    public String getSource() { return source; }
    public String getSourceType() { return sourceType; }
    public Instant getReceivedAt() { return receivedAt; }
}
