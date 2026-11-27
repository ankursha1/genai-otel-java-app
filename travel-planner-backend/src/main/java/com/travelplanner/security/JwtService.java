package com.travelplanner.security;

import com.travelplanner.config.AppProperties;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.MacAlgorithm;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.Map;
import java.util.Optional;

/**
 * JWT creation and verification (HMAC, default HS256, {@code sub} = user id, {@code exp}).
 * Equivalent of {@code create_access_token} / {@code decode_token} in the Python backend.
 */
@Service
public class JwtService {

    private static final int MIN_SECRET_BYTES = 32;

    private final SecretKey key;
    private final MacAlgorithm algorithm;
    private final Duration defaultExpiry;

    public JwtService(AppProperties properties) {
        String secret = properties.secretKey();
        if (secret == null || secret.isBlank()) {
            throw new IllegalStateException("SECRET_KEY is not set");
        }
        byte[] secretBytes = secret.getBytes(StandardCharsets.UTF_8);
        if (secretBytes.length < MIN_SECRET_BYTES) {
            throw new IllegalStateException("SECRET_KEY must be at least " + MIN_SECRET_BYTES + " bytes long");
        }
        this.algorithm = resolve(properties.algorithm());
        this.key = new SecretKeySpec(secretBytes, "HmacSHA256");
        this.defaultExpiry = Duration.ofMinutes(properties.accessTokenExpireMinutes());
        // Fail fast if the key is too short for the configured algorithm (for example HS512)
        createAccessToken(Map.of("sub", "startup-check"));
    }

    public String createAccessToken(Map<String, Object> data) {
        return createAccessToken(data, defaultExpiry);
    }

    public String createAccessToken(Map<String, Object> data, Duration expiresIn) {
        return Jwts.builder()
                .claims(data)
                .expiration(Date.from(Instant.now().plus(expiresIn)))
                .signWith(key, algorithm)
                .compact();
    }

    /** Returns the claims of a valid, unexpired token; empty for anything else. */
    public Optional<Claims> decode(String token) {
        try {
            return Optional.of(Jwts.parser().verifyWith(key).build().parseSignedClaims(token).getPayload());
        } catch (JwtException | IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    private static MacAlgorithm resolve(String name) {
        return switch (name == null ? "HS256" : name.toUpperCase()) {
            case "HS256" -> Jwts.SIG.HS256;
            case "HS384" -> Jwts.SIG.HS384;
            case "HS512" -> Jwts.SIG.HS512;
            default -> throw new IllegalStateException("Unsupported JWT ALGORITHM: " + name);
        };
    }
}
