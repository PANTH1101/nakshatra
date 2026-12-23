package com.nakshatra.auth.dto;

/**
 * Response containing the Google authorization URL to start explicit account linking.
 */
public record GoogleLinkStartResponse(String authorizationUrl) {
}
