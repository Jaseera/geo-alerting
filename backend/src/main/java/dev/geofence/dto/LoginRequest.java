package dev.geofence.dto;

/** POST /api/v1/auth/login body. */
public record LoginRequest(String username, String password) {
}
