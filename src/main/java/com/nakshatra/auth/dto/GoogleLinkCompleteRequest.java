package com.nakshatra.auth.dto;

import jakarta.validation.constraints.NotBlank;

/**
 * Request payload to complete authenticated Google account linking.
 */
public record GoogleLinkCompleteRequest(
        @NotBlank(message = "Authorization code is required")
        String code,

        @NotBlank(message = "OAuth state is required")
        String state
) {
}
