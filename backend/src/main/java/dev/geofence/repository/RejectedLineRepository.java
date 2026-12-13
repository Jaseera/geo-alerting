package dev.geofence.repository;

import dev.geofence.entity.RejectedLine;
import java.util.List;
import org.springframework.data.domain.Limit;
import org.springframework.data.repository.Repository;

/** Read-only access to stored rejected lines (R6). Rows are written in bulk by IngestRepository. */
public interface RejectedLineRepository extends Repository<RejectedLine, Long> {

    /** Keyset page: lines with an id greater than {@code after}, oldest first. */
    List<RejectedLine> findByRejectionIdGreaterThanOrderByRejectionIdAsc(long after, Limit limit);
}
