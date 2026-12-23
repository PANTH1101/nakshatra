package com.nakshatra.auth.service;

import com.nakshatra.auth.entity.Role;
import com.nakshatra.auth.entity.User;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jws;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import javax.crypto.SecretKey;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Issues and validates stateless HMAC-SHA256 JWT access tokens.
 */
@Service
public class JwtService {

    private static final int MIN_KEY_BYTES = 32;
    private static final String ROLES_CLAIM = "roles";
    private static final String ROLE_CLAIM = "role";

    private final SecretKey signingKey;
    private final long expirationSeconds;

    public JwtService(
            @Value("${app.jwt.secret}") String base64Secret,
            @Value("${app.jwt.expiration-seconds:600}") long expirationSeconds) {
        if (base64Secret == null || base64Secret.isBlank()) {
            throw new IllegalStateException("app.jwt.secret must be configured");
        }
        byte[] keyBytes = Decoders.BASE64.decode(base64Secret.trim());
        if (keyBytes.length < MIN_KEY_BYTES) {
            throw new IllegalStateException("app.jwt.secret must decode to at least 32 bytes (256 bits)");
        }
        if (expirationSeconds <= 0) {
            throw new IllegalStateException("app.jwt.expiration-seconds must be positive");
        }
        this.signingKey = Keys.hmacShaKeyFor(keyBytes);
        this.expirationSeconds = expirationSeconds;
    }

    public String generateAccessToken(User user) {
        Objects.requireNonNull(user, "user must not be null");
        var now = Instant.now();
        var expiresAt = now.plusSeconds(expirationSeconds);
        List<String> roleNames = user.getRoles().stream()
                .map(Role::name)
                .sorted()
                .toList();
        String primaryRole = roleNames.isEmpty() ? null : roleNames.getFirst();

        var builder = Jwts.builder()
                .subject(user.getId().toString())
                .claim(ROLES_CLAIM, roleNames)
                .issuedAt(Date.from(now))
                .expiration(Date.from(expiresAt));
        if (primaryRole != null) {
            builder.claim(ROLE_CLAIM, primaryRole);
        }
        return builder.signWith(signingKey, Jwts.SIG.HS256).compact();
    }

    public Claims parseAndValidate(String token) throws JwtException {
        Jws<Claims> jws = Jwts.parser()
                .verifyWith(signingKey)
                .build()
                .parseSignedClaims(token);
        if (!Jwts.SIG.HS256.getId().equals(jws.getHeader().getAlgorithm())) {
            throw new JwtException("Unsupported JWT algorithm");
        }
        Claims claims = jws.getPayload();
        extractUserId(claims);
        extractRoles(claims);
        return claims;
    }

    public UUID extractUserId(Claims claims) {
        String subject = claims.getSubject();
        if (subject == null || subject.isBlank()) {
            throw new JwtException("JWT subject is missing");
        }
        try {
            return UUID.fromString(subject);
        } catch (IllegalArgumentException exception) {
            throw new JwtException("JWT subject is not a valid UUID", exception);
        }
    }

    public List<String> extractRoles(Claims claims) {
        Object rawRoles = claims.get(ROLES_CLAIM);
        if (rawRoles instanceof List<?> list) {
            return list.stream().map(Object::toString).map(JwtService::validateRoleName).toList();
        }
        Object singleRole = claims.get(ROLE_CLAIM);
        if (singleRole != null) {
            return List.of(validateRoleName(singleRole.toString()));
        }
        return List.of();
    }

    private static String validateRoleName(String roleName) {
        try {
            return Role.valueOf(roleName).name();
        } catch (IllegalArgumentException exception) {
            throw new JwtException("Invalid role claim in JWT", exception);
        }
    }

    public long getExpirationSeconds() {
        return expirationSeconds;
    }
}
