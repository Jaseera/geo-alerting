package dev.geofence.dto;

/** POST /api/v1/auth/login answer (openapi: LoginResponse). */
public record LoginResponse(String accessToken, String tokenType, long expiresInSec, UserResponse user) {
}
