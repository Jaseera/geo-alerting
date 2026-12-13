package dev.geofence.security;

import dev.geofence.service.TokenService;
import dev.geofence.web.ProblemCode;
import dev.geofence.web.ProblemWriter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Optional;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Every /api/** request except login needs a valid bearer token. Role checks happen in the
 * controllers through {@link Auth#require}, next to the endpoint they protect.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class AuthFilter extends OncePerRequestFilter {

    static final String ATTR = AuthFilter.class.getName() + ".principal";

    private final TokenService tokens;
    private final ProblemWriter problems;

    public AuthFilter(TokenService tokens, ProblemWriter problems) {
        this.tokens = tokens;
        this.problems = problems;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        return !path.startsWith("/api/") || path.equals("/api/v1/auth/login");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String header = request.getHeader("Authorization");
        Optional<Principal> principal = Optional.empty();
        if (header != null && header.regionMatches(true, 0, "Bearer ", 0, 7)) {
            principal = tokens.verify(header.substring(7).trim());
        }
        if (principal.isEmpty()) {
            response.setHeader("WWW-Authenticate", "Bearer");
            problems.write(response, ProblemCode.UNAUTHENTICATED, "A valid bearer token is required",
                    request.getRequestURI());
            return;
        }
        request.setAttribute(ATTR, principal.get());
        chain.doFilter(request, response);
    }
}
