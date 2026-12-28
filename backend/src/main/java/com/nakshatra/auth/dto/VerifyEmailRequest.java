package com.nakshatra.auth.dto;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Accepts a new emailed code or a previously sent verification link. */
public record VerifyEmailRequest(
        @Size(max = 255) String token,
        @Email @Size(max = 255) String email,
        @Pattern(regexp = "[0-9]{6}") String code
) {
    public VerifyEmailRequest(String token) {
        this(token, null, null);
    }

    @AssertTrue(message = "Provide an email and verification code, or a verification link token")
    public boolean isValidVerification() {
        if (token != null) return !token.isBlank() && email == null && code == null;
        return email != null && !email.isBlank() && code != null;
    }
}
