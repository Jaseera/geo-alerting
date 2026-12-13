package dev.geofence.dto;

/** The signed-in user: login answer and GET /api/v1/auth/me. */
public record UserResponse(String username, String role) {
}
