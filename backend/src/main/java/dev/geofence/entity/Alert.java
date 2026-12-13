package dev.geofence.entity;

import dev.geofence.model.AlertStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

/**
 * Table {@code alert} (V2). Rows are created and changed only by the SQL in AlertRepository and
 * IngestRepository: the partial unique index (R3), the row lock (R4) and the audit trigger (R5)
 * live in the database, so no JPA dirty-checking ever writes this table.
 */
@Entity
@Table(name = "alert")
public class Alert {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "alert_id")
    private long alertId;

    @Column(name = "asset_id", nullable = false, length = 32)
    private String assetId;

    @Column(name = "zone_id", nullable = false, length = 32)
    private String zoneId;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 16)
    private AlertStatus status;

    @Column(name = "opened_at", nullable = false)
    private Instant openedAt;

    @Column(name = "trigger_report_id", nullable = false, length = 64)
    private String triggerReportId;

    @Column(name = "trigger_observed_at", nullable = false)
    private Instant triggerObservedAt;

    @Column(name = "claimed_by", length = 64)
    private String claimedBy;

    @Column(name = "claimed_at")
    private Instant claimedAt;

    @Column(name = "resolved_by", length = 64)
    private String resolvedBy;

    @Column(name = "resolved_at")
    private Instant resolvedAt;

    @Column(name = "resolution_note", length = 500)
    private String resolutionNote;

    @Column(name = "last_actor", nullable = false, length = 64)
    private String lastActor;

    /** Bumped by every UPDATE; the console uses it to order live updates. Not a JPA @Version. */
    @Column(name = "version", nullable = false)
    private int version;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Alert() {
        // for JPA
    }

    public Alert(long alertId, String assetId, String zoneId, AlertStatus status, Instant openedAt,
                 String triggerReportId, Instant triggerObservedAt, String claimedBy, Instant claimedAt,
                 String resolvedBy, Instant resolvedAt, String resolutionNote, int version) {
        this.alertId = alertId;
        this.assetId = assetId;
        this.zoneId = zoneId;
        this.status = status;
        this.openedAt = openedAt;
        this.triggerReportId = triggerReportId;
        this.triggerObservedAt = triggerObservedAt;
        this.claimedBy = claimedBy;
        this.claimedAt = claimedAt;
        this.resolvedBy = resolvedBy;
        this.resolvedAt = resolvedAt;
        this.resolutionNote = resolutionNote;
        this.version = version;
    }

    public long getAlertId() { return alertId; }
    public String getAssetId() { return assetId; }
    public String getZoneId() { return zoneId; }
    public AlertStatus getStatus() { return status; }
    public Instant getOpenedAt() { return openedAt; }
    public String getTriggerReportId() { return triggerReportId; }
    public Instant getTriggerObservedAt() { return triggerObservedAt; }
    public String getClaimedBy() { return claimedBy; }
    public Instant getClaimedAt() { return claimedAt; }
    public String getResolvedBy() { return resolvedBy; }
    public Instant getResolvedAt() { return resolvedAt; }
    public String getResolutionNote() { return resolutionNote; }
    public String getLastActor() { return lastActor; }
    public int getVersion() { return version; }
    public Instant getUpdatedAt() { return updatedAt; }
}
