package dev.geofence.repository;

import dev.geofence.entity.AlertAudit;
import java.util.List;
import org.springframework.data.domain.Limit;
import org.springframework.data.repository.Repository;

/** Read-only access to the append-only audit trail (R5). Extends the bare Repository marker, not
 *  JpaRepository, so no save/delete method exists to call by mistake. */
public interface AlertAuditRepository extends Repository<AlertAudit, Long> {

    /** One alert's trail, oldest first, bounded by limit (house convention: every list is bounded). */
    List<AlertAudit> findByAlertIdOrderByAuditIdAsc(long alertId, Limit limit);
}
