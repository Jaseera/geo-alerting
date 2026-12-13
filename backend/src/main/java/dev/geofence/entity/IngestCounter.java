package dev.geofence.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Table {@code ingest_counter} (V1): running totals, sharded 16 ways so parallel batches do not queue on
 *  one hot row. Incremented in SQL by IngestRepository in the batch's transaction; summed by StatsRepository. */
@Entity
@Table(name = "ingest_counter")
public class IngestCounter {

    @Id
    @Column(name = "shard")
    private short shard;

    @Column(name = "received", nullable = false)
    private long received;

    @Column(name = "accepted", nullable = false)
    private long accepted;

    @Column(name = "duplicates", nullable = false)
    private long duplicates;

    @Column(name = "rejected", nullable = false)
    private long rejected;

    protected IngestCounter() {
        // for JPA
    }

    public short getShard() { return shard; }
    public long getReceived() { return received; }
    public long getAccepted() { return accepted; }
    public long getDuplicates() { return duplicates; }
    public long getRejected() { return rejected; }
}
