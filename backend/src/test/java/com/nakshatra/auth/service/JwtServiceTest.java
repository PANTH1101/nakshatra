package com.nakshatra.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nakshatra.auth.entity.Role;
import com.nakshatra.auth.entity.User;
import com.nakshatra.auth.entity.UserStatus;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

class JwtServiceTest {

    private static final String SECRET_A =
            "dGVzdC1qd3Qtc2VjcmV0LWtleS1mb3ItbmFrc2hhdHJhLWludGVncmF0aW9uLXRlc3RzLTI1Ng==";
    private static final String SECRET_B =
            "YW5vdGhlci1qd3Qtc2VjcmV0LWtleS1mb3ItbmFrc2hhdHJhLXRlc3RpbmctMjU2LWJpdHM=";

    @Test
    void generatesAndValidatesAccessTokenWithTenMinuteExpiryAndClaims() {
        var jwtService = new JwtService(SECRET_A, 600);
        var userId = UUID.randomUUID();
        var user = new User("active@example.com", "hash", UserStatus.ACTIVE);
        ReflectionTestUtils.setField(user, "id", userId);
        user.addRole(Role.APPLICANT);

        Instant before = Instant.now();
        String token = jwtService.generateAccessToken(user);
        Instant after = Instant.now();

        Claims claims = jwtService.parseAndValidate(token);
        assertThat(jwtService.extractUserId(claims)).isEqualTo(userId);
        assertThat(jwtService.extractRoles(claims)).containsExactly("APPLICANT");
        assertThat(claims.get("role", String.class)).isEqualTo("APPLICANT");
        assertThat(claims.getExpiration().toInstant())
                .isAfterOrEqualTo(before.plusSeconds(599))
                .isBeforeOrEqualTo(after.plusSeconds(601));
    }

    @Test
    void rejectsTamperedToken() {
        var jwtService = new JwtService(SECRET_A, 600);
        var user = new User("active@example.com", "hash", UserStatus.ACTIVE);
        ReflectionTestUtils.setField(user, "id", UUID.randomUUID());
        user.addRole(Role.RECRUITER);

        String token = jwtService.generateAccessToken(user);
        String[] parts = token.split("\\.");
        String tampered = parts[0] + "." + parts[1] + ".invalidsignature";

        assertThatThrownBy(() -> jwtService.parseAndValidate(tampered))
                .isInstanceOf(JwtException.class);
    }

    @Test
    void rejectsTokenSignedWithDifferentSecret() {
        var issuer = new JwtService(SECRET_A, 600);
        var verifier = new JwtService(SECRET_B, 600);
        var user = new User("active@example.com", "hash", UserStatus.ACTIVE);
        ReflectionTestUtils.setField(user, "id", UUID.randomUUID());
        user.addRole(Role.APPLICANT);

        String token = issuer.generateAccessToken(user);

        assertThatThrownBy(() -> verifier.parseAndValidate(token))
                .isInstanceOf(JwtException.class);
    }

    @Test
    void rejectsExpiredToken() {
        var jwtService = new JwtService(SECRET_A, 600);
        var key = Keys.hmacShaKeyFor(Decoders.BASE64.decode(SECRET_A));
        String expiredToken = Jwts.builder()
                .subject(UUID.randomUUID().toString())
                .issuedAt(Date.from(Instant.now().minusSeconds(1200)))
                .expiration(Date.from(Instant.now().minusSeconds(600)))
                .signWith(key)
                .compact();

        assertThatThrownBy(() -> jwtService.parseAndValidate(expiredToken))
                .isInstanceOf(ExpiredJwtException.class);
    }

    @Test
    void rejectsNonHs256AndInvalidRoleClaims() {
        var jwtService = new JwtService(SECRET_A, 600);
        var key = Keys.hmacShaKeyFor(Decoders.BASE64.decode(SECRET_A));
        String hs384Token = Jwts.builder()
                .subject(UUID.randomUUID().toString())
                .claim("roles", List.of("APPLICANT"))
                .expiration(Date.from(Instant.now().plusSeconds(600)))
                .signWith(key, Jwts.SIG.HS384)
                .compact();
        assertThatThrownBy(() -> jwtService.parseAndValidate(hs384Token))
                .isInstanceOf(JwtException.class);

        String invalidRoleToken = Jwts.builder()
                .subject(UUID.randomUUID().toString())
                .claim("roles", List.of("SUPER_HACKER"))
                .expiration(Date.from(Instant.now().plusSeconds(600)))
                .signWith(key, Jwts.SIG.HS256)
                .compact();
        assertThatThrownBy(() -> jwtService.parseAndValidate(invalidRoleToken))
                .isInstanceOf(JwtException.class);
    }
}
