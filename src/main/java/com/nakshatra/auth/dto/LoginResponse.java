package com.nakshatra.auth.dto;

/**
 * Response payload returned after successful login.
 */
public record LoginResponse(
        String accessToken,
        String tokenType,
        long expiresIn
) {
}
