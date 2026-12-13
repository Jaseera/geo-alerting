package dev.geofence.service;

import dev.geofence.entity.Alert;
import dev.geofence.entity.AlertAudit;
import dev.geofence.model.AlertStatus;
import dev.geofence.repository.AlertAuditRepository;
import dev.geofence.repository.AlertRepository;
import dev.geofence.security.Principal;
import dev.geofence.web.ApiException;
import dev.geofence.web.ProblemCode;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.List;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Transaction boundary for alert commands: lock, decide (pure), update. Audit row by DB trigger (R5). */
@Service
public class AlertService {

    /** An alert changes state at most a handful of times; this bound only keeps the list finite. */
    private static final Limit MAX_AUDIT_ENTRIES = Limit.of(1000);

    private final AlertRepository repo;
    private final AlertAuditRepository audits;
    private final MeterRegistry meters;

    public AlertService(AlertRepository repo, AlertAuditRepository audits, MeterRegistry meters) {
        this.repo = repo;
        this.audits = audits;
        this.meters = meters;
    }

    @Transactional
    public Alert claim(long id, Principal who) {
        Alert a = locked(id);
        return apply("claim", id, AlertCommands.claim(a, who), a, () -> repo.claim(id, who.username()));
    }

    @Transactional
    public Alert release(long id, Principal who) {
        Alert a = locked(id);
        return apply("release", id, AlertCommands.release(a, who), a, () -> repo.release(id, who.username()));
    }

    @Transactional
    public Alert resolve(long id, Principal who, String note) {
        if (note == null || note.isBlank() || note.length() > 500) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "note must be 1 to 500 characters and not blank");
        }
        Alert a = locked(id);
        return apply("resolve", id, AlertCommands.resolve(a, who), a, () -> repo.resolve(id, who.username(), note));
    }

    @Transactional(readOnly = true)
    public Alert get(long id) {
        return repo.find(id).orElseThrow(() -> new ApiException(ProblemCode.NOT_FOUND, "No alert " + id));
    }

    @Transactional(readOnly = true)
    public List<AlertAudit> audit(long id) {
        get(id);   // 404 for an unknown alert
        return audits.findByAlertIdOrderByAuditIdAsc(id, MAX_AUDIT_ENTRIES);
    }

    @Transactional(readOnly = true)
    public List<Alert> list(AlertStatus status, String assetId, String zoneId, long after, int limit) {
        return repo.list(status, assetId, zoneId, after, limit);
    }

    private Alert locked(long id) {
        return repo.lock(id).orElseThrow(() -> new ApiException(ProblemCode.NOT_FOUND, "No alert " + id));
    }

    private Alert apply(String cmd, long id, AlertCommands.Decision d, Alert before, Runnable update) {
        meters.counter("alerts.commands", "command", cmd, "result", d.kind().name()).increment();
        return switch (d.kind()) {
            case REFUSE -> throw new ApiException(d.refusal(), d.detail());
            case NOOP -> before;
            case APPLY -> {
                update.run();
                yield repo.find(id).orElseThrow();
            }
        };
    }
}
