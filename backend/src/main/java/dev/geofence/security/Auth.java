package dev.geofence.security;

import dev.geofence.web.ApiException;
import dev.geofence.web.ProblemCode;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Arrays;

/** Explicit role checks, written at the top of each controller method. */
public final class Auth {

    private Auth() {
    }

    public static Principal require(HttpServletRequest request, Role... allowed) {
        Object p = request.getAttribute(AuthFilter.ATTR);
        if (!(p instanceof Principal principal)) {
            throw new ApiException(ProblemCode.UNAUTHENTICATED, "A valid bearer token is required");
        }
        if (allowed.length > 0 && Arrays.stream(allowed).noneMatch(principal::is)) {
            throw new ApiException(ProblemCode.FORBIDDEN, "Role " + principal.role() + " may not call this endpoint");
        }
        return principal;
    }
}
