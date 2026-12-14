package dev.geofence.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

/** Table {@code backfill_progress} (V3, CR-1): resumable progress of the source_type backfill job
 *  (APP_MODE=backfill, see tools/BackfillMain and docs/CR-1.md). */
@Entity
@Table(name = "backfill_progress")
public class BackfillProgress {

    @Id
    @Column(name = "job", length = 64)
    private String job;

    @Column(name = "last_key", nullable = false, length = 64)
    private String lastKey;

    @Column(name = "rows_done", nullable = false)
    private long rowsDone;

    @Column(name = "finished", nullable = false)
    private boolean finished;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected BackfillProgress() {
        // for JPA
    }

    public String getJob() { return job; }
    public String getLastKey() { return lastKey; }
    public long getRowsDone() { return rowsDone; }
    public boolean isFinished() { return finished; }
    public Instant getUpdatedAt() { return updatedAt; }
}
