package dev.geofence.controller;

import dev.geofence.dto.HealthResponse;
import dev.geofence.dto.RejectionPage;
import dev.geofence.dto.RejectionResponse;
import dev.geofence.dto.StatsResponse;
import dev.geofence.security.Auth;
import dev.geofence.security.Role;
import dev.geofence.service.OpsService;
import dev.geofence.web.Limits;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class OpsController {

    private final OpsService ops;

    public OpsController(OpsService ops) {
        this.ops = ops;
    }

    /** Readiness of this instance: 200 only when it can reach the database. */
    @GetMapping("/health")
    public ResponseEntity<HealthResponse> health() {
        return ops.databaseUp() ? ResponseEntity.ok(new HealthResponse("UP"))
                : ResponseEntity.status(503).body(new HealthResponse("DOWN"));
    }

    @GetMapping("/api/v1/stats")
    public StatsResponse stats(HttpServletRequest req) {
        Auth.require(req);
        return ops.stats();
    }

    /** R6: every rejected line can be inspected later (what, why, when). Supervisor only. */
    @GetMapping("/api/v1/rejections")
    public RejectionPage rejections(HttpServletRequest req, @RequestParam(required = false) String limit,
                                    @RequestParam(required = false) Long after) {
        Auth.require(req, Role.SUPERVISOR);
        int n = Limits.parse(limit, 100, 500);
        List<RejectionResponse> items = ops.rejections(after == null ? 0 : after, n).stream()
                .map(RejectionResponse::from).toList();
        Long next = items.size() == n ? items.get(items.size() - 1).rejectionId() : null;
        return new RejectionPage(items, next);
    }
}
