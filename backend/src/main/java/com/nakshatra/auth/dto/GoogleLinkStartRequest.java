package com.nakshatra.auth.dto;

/**
 * Request payload to initiate authenticated Google account linking.
 * {@code currentPassword} is required when the Nakshatra account has a password set.
 */
public record GoogleLinkStartRequest(String currentPassword) {
}
