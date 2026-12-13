package dev.geofence.security;

public record Principal(String username, Role role) {

    public boolean is(Role r) {
        return role == r;
    }
}
