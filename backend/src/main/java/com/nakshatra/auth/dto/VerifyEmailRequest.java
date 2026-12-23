package com.nakshatra.auth.dto;

import jakarta.validation.constraints.NotBlank;

/**
 * Request payload for verifying an account email address.
 */
public record VerifyEmailRequest(
        @NotBlank(message = "Verification token is required")
        String token
) {
}
