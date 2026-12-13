package dev.geofence.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import org.hibernate.annotations.Immutable;

/** Table {@code rejected_line} (V1): every rejected line, for later inspection (R6). Written in bulk by
 *  IngestRepository in the batch's transaction; read through RejectedLineRepository. */
@Entity
@Immutable
@Table(name = "rejected_line")
public class RejectedLine {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "rejection_id")
    private long rejectionId;

    @Column(name = "received_at", nullable = false)
    private Instant receivedAt;

    @Column(name = "request_id", length = 64)
    private String requestId;

    @Column(name = "line_no", nullable = false)
    private int lineNo;

    @Column(name = "code", nullable = false, length = 32)
    private String code;

    @Column(name = "detail", nullable = false, length = 500)
    private String detail;

    @Column(name = "raw_line", nullable = false, length = 2000)
    private String rawLine;

    @Column(name = "raw_length", nullable = false)
    private int rawLength;

    protected RejectedLine() {
        // for JPA
    }

    public long getRejectionId() { return rejectionId; }
    public Instant getReceivedAt() { return receivedAt; }
    public String getRequestId() { return requestId; }
    public int getLineNo() { return lineNo; }
    public String getCode() { return code; }
    public String getDetail() { return detail; }
    public String getRawLine() { return rawLine; }
    public int getRawLength() { return rawLength; }
}
