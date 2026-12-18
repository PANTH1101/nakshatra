package com.nakshatra.auth.dto;

import com.nakshatra.auth.validation.ValidPassword;
import jakarta.validation.constraints.NotBlank;

/**
 * Request payload for completing a password reset using a one-time reset token.
 */
public record ResetPasswordRequest(
        @NotBlank(message = "Reset token is required")
        String token,

        @ValidPassword
        String newPassword
) {
}
