package com.nakshatra.auth.dto;

import com.nakshatra.auth.entity.Role;
import com.nakshatra.auth.validation.ValidPassword;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Request payload for user registration.
 */
public record RegisterRequest(
        @NotBlank(message = "Email is required")
        @Email(message = "Email must be a valid email address")
        @Size(max = 255, message = "Email must not exceed 255 characters")
        String email,

        @ValidPassword
        String password,

        @NotNull(message = "Role is required")
        Role role
) {
}
