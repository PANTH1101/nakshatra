package com.nakshatra.auth.service;

/**
 * Client abstraction for Google OAuth2 authorization code exchange and ID token verification.
 */
public interface GoogleOAuthClient {

    GoogleTokenResponse exchangeAuthorizationCode(String code, String codeVerifier, String redirectUri);

    GoogleIdTokenClaims verifyIdToken(String idToken);

    record GoogleTokenResponse(String idToken) {
    }

    record GoogleIdTokenClaims(String subject, String email, boolean emailVerified) {
    }
}
