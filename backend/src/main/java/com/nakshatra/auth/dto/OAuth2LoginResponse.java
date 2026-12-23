package com.nakshatra.auth.dto;

/**
 * Response payload returned after successful Google OAuth2 authentication.
 */
public record OAuth2LoginResponse(
        String accessToken,
        String tokenType,
        long expiresIn,
        boolean isNewUser
) {
}
