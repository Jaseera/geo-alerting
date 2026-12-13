package dev.geofence.controller;

import dev.geofence.dto.AlertResponse;
import dev.geofence.dto.AuditEntryResponse;
import dev.geofence.dto.CursorPage;
import dev.geofence.dto.ItemList;
import dev.geofence.dto.ResolveRequest;
import dev.geofence.entity.Alert;
import dev.geofence.model.AlertStatus;
import dev.geofence.security.Auth;
import dev.geofence.security.Principal;
import dev.geofence.security.Role;
import dev.geofence.service.AlertService;
import dev.geofence.web.ApiException;
import dev.geofence.web.Limits;
import dev.geofence.web.ProblemCode;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Alert list, detail, audit trail and the lifecycle commands (brief, table 6). */
@RestController
@RequestMapping("/api/v1/alerts")
public class AlertController {

    private final AlertService service;

    public AlertController(AlertService service) {
        this.service = service;
    }

    @GetMapping
    public CursorPage<AlertResponse> list(HttpServletRequest req,
                                          @RequestParam(required = false) String status,
                                          @RequestParam(required = false) String assetId,
                                          @RequestParam(required = false) String zoneId,
                                          @RequestParam(required = false) String limit,
                                          @RequestParam(required = false) String cursor) {
        Auth.require(req, Role.OPERATOR, Role.SUPERVISOR);
        int n = Limits.parse(limit, 100, 500);
        AlertStatus st = null;
        if (status != null) {
            try {
                st = AlertStatus.valueOf(status);
            } catch (IllegalArgumentException e) {
                throw new ApiException(ProblemCode.VALIDATION_FAILED, "status must be OPEN, CLAIMED or RESOLVED");
            }
        }
        long after = decodeCursor(cursor);
        List<Alert> rows = service.list(st, assetId, zoneId, after, n + 1);
        boolean more = rows.size() > n;
        List<Alert> page = more ? rows.subList(0, n) : rows;
        return new CursorPage<>(page.stream().map(AlertResponse::from).toList(),
                more ? encodeCursor(page.get(page.size() - 1).getAlertId()) : null);
    }

    @GetMapping("/{alertId}")
    public AlertResponse get(HttpServletRequest req, @PathVariable String alertId) {
        Auth.require(req, Role.OPERATOR, Role.SUPERVISOR);
        return AlertResponse.from(service.get(id(alertId)));
    }

    @GetMapping("/{alertId}/audit")
    public ItemList<AuditEntryResponse> audit(HttpServletRequest req, @PathVariable String alertId) {
        Auth.require(req, Role.OPERATOR, Role.SUPERVISOR);
        return new ItemList<>(service.audit(id(alertId)).stream().map(AuditEntryResponse::from).toList());
    }

    @PostMapping("/{alertId}/claim")
    public AlertResponse claim(HttpServletRequest req, @PathVariable String alertId) {
        Principal p = Auth.require(req, Role.OPERATOR, Role.SUPERVISOR);
        return AlertResponse.from(service.claim(id(alertId), p));
    }

    @PostMapping("/{alertId}/release")
    public AlertResponse release(HttpServletRequest req, @PathVariable String alertId) {
        Principal p = Auth.require(req, Role.OPERATOR, Role.SUPERVISOR);
        return AlertResponse.from(service.release(id(alertId), p));
    }

    @PostMapping(path = "/{alertId}/resolve", consumes = "application/json")
    public AlertResponse resolve(HttpServletRequest req, @PathVariable String alertId,
                                 @RequestBody(required = false) ResolveRequest body) {
        Principal p = Auth.require(req, Role.OPERATOR, Role.SUPERVISOR);
        return AlertResponse.from(service.resolve(id(alertId), p, body == null ? null : body.note()));
    }

    static long id(String s) {
        try {
            long v = Long.parseLong(s);
            if (v > 0) {
                return v;
            }
        } catch (NumberFormatException ignored) {
            // fall through
        }
        throw new ApiException(ProblemCode.NOT_FOUND, "No alert " + s);
    }

    static String encodeCursor(long id) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(("a:" + id).getBytes(StandardCharsets.UTF_8));
    }

    static long decodeCursor(String c) {
        if (c == null || c.isEmpty()) {
            return 0;
        }
        try {
            String s = new String(Base64.getUrlDecoder().decode(c), StandardCharsets.UTF_8);
            if (s.startsWith("a:")) {
                return Long.parseLong(s.substring(2));
            }
        } catch (IllegalArgumentException ignored) {
            // fall through
        }
        throw new ApiException(ProblemCode.VALIDATION_FAILED, "cursor is not valid");
    }
}
