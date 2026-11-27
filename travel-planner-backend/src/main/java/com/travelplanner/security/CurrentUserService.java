package com.travelplanner.security;

import com.travelplanner.api.ApiException;
import com.travelplanner.domain.User;
import com.travelplanner.repository.UserRepository;
import io.jsonwebtoken.Claims;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.util.Map;

/** Equivalent of {@code get_current_user} and {@code get_demo_user} in backend/app/api/deps.py. */
@Service
public class CurrentUserService {

    public static final String DEMO_EMAIL = "demo@travelplanner.com";

    private static final String BEARER_PREFIX = "Bearer ";

    private final JwtService jwtService;
    private final UserRepository users;

    public CurrentUserService(JwtService jwtService, UserRepository users) {
        this.jwtService = jwtService;
        this.users = users;
    }

    /**
     * Resolves the user from an {@code Authorization: Bearer <token>} header.
     *
     * @throws ApiException 403 when the header is missing (FastAPI HTTPBearer behaviour), 401 when the
     *                      token is invalid or the user does not exist
     */
    public User fromAuthorizationHeader(String authorization) {
        if (authorization == null || !authorization.regionMatches(true, 0, BEARER_PREFIX, 0, BEARER_PREFIX.length())) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Not authenticated");
        }
        String token = authorization.substring(BEARER_PREFIX.length()).trim();

        Claims claims = jwtService.decode(token).orElseThrow(() -> new ApiException(
                HttpStatus.UNAUTHORIZED, "Invalid authentication credentials",
                Map.of("WWW-Authenticate", "Bearer")));

        String subject = claims.getSubject();
        if (subject == null) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "Invalid token payload");
        }
        Integer userId;
        try {
            userId = Integer.valueOf(subject);
        } catch (NumberFormatException e) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "Invalid token payload");
        }
        return users.findById(userId)
                .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "User not found"));
    }

    /** Returns the demo user, creating it on first use. Safe against concurrent first requests. */
    public User demoUser() {
        return users.findByEmail(DEMO_EMAIL).orElseGet(() -> {
            try {
                return users.saveAndFlush(new User(DEMO_EMAIL, "Demo User"));
            } catch (DataIntegrityViolationException e) {
                return users.findByEmail(DEMO_EMAIL).orElseThrow(() -> e);
            }
        });
    }
}
