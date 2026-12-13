package dev.geofence.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import org.hibernate.annotations.Immutable;

/**
 * Table {@code alert_audit} (V2). Append-only (R5): rows are written only by the database trigger
 * on {@code alert}, in the same transaction as the state change; UPDATE/DELETE are refused by a
 * trigger. Read-only here.
 */
@Entity
@Immutable
@Table(name = "alert_audit")
public class AlertAudit {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "audit_id")
    private long auditId;

    @Column(name = "alert_id", nullable = false)
    private long alertId;

    @Column(name = "at", nullable = false)
    private Instant at;

    @Column(name = "actor", nullable = false, length = 64)
    private String actor;

    @Column(name = "action", nullable = false, length = 16)
    private String action;

    @Column(name = "from_status", length = 16)
    private String fromStatus;

    @Column(name = "to_status", nullable = false, length = 16)
    private String toStatus;

    protected AlertAudit() {
        // for JPA
    }

    public long getAuditId() { return auditId; }
    public long getAlertId() { return alertId; }
    public Instant getAt() { return at; }
    public String getActor() { return actor; }
    public String getAction() { return action; }
    public String getFromStatus() { return fromStatus; }
    public String getToStatus() { return toStatus; }
}
