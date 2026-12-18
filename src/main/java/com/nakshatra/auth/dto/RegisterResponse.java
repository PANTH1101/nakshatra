package com.nakshatra.auth.dto;

import com.nakshatra.auth.entity.Role;
import com.nakshatra.auth.entity.UserStatus;
import java.util.UUID;

/**
 * Response payload returned after successful user registration.
 */
public record RegisterResponse(
        UUID userId,
        String email,
        Role role,
        UserStatus status
) {
}
