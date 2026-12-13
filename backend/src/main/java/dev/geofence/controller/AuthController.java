package dev.geofence.controller;

import dev.geofence.dto.LoginRequest;
import dev.geofence.dto.LoginResponse;
import dev.geofence.dto.UserResponse;
import dev.geofence.security.Auth;
import dev.geofence.security.Principal;
import dev.geofence.security.UserDirectory;
import dev.geofence.service.TokenService;
import dev.geofence.web.ApiException;
import dev.geofence.web.ProblemCode;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class AuthController {

    private static final Logger log = LoggerFactory.getLogger(AuthController.class);

    private final UserDirectory users;
    private final TokenService tokens;

    public AuthController(UserDirectory users, TokenService tokens) {
        this.users = users;
        this.tokens = tokens;
    }

    @PostMapping(path = "/api/v1/auth/login", consumes = "application/json", produces = "application/json")
    public LoginResponse login(@RequestBody LoginRequest body) {
        if (body == null || body.username() == null || body.password() == null) {
            throw new ApiException(ProblemCode.UNAUTHENTICATED, "Invalid username or password");
        }
        Principal p = users.authenticate(body.username(), body.password())
                .orElseThrow(() -> {
                    log.info("Login refused");   // no username: it may be a mistyped password
                    return new ApiException(ProblemCode.UNAUTHENTICATED, "Invalid username or password");
                });
        log.atInfo().addKeyValue("user", p.username()).log("Login");
        return new LoginResponse(tokens.issue(p), "Bearer", tokens.ttlSeconds(),
                new UserResponse(p.username(), p.role().name()));
    }

    /** Small helper for the console: who am I (role) for a stored token. */
    @GetMapping("/api/v1/auth/me")
    public UserResponse me(HttpServletRequest request) {
        Principal p = Auth.require(request);
        return new UserResponse(p.username(), p.role().name());
    }
}
