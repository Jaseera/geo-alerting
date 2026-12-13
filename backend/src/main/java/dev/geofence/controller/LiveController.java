package dev.geofence.controller;

import dev.geofence.security.Auth;
import dev.geofence.security.Role;
import dev.geofence.service.LiveHub;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** Server-sent events. The console reads it with fetch() so the token travels in the
 *  Authorization header, never in a URL (URLs end up in access logs). */
@RestController
public class LiveController {

    private final LiveHub hub;

    public LiveController(LiveHub hub) {
        this.hub = hub;
    }

    @GetMapping(path = "/api/v1/live", produces = "text/event-stream")
    public SseEmitter live(HttpServletRequest req) {
        Auth.require(req, Role.OPERATOR, Role.SUPERVISOR);
        return hub.connect();
    }
}
