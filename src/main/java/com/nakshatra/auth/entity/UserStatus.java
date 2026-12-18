package com.nakshatra.auth.entity;

/**
 * Account lifecycle statuses persisted in {@code app.users.status}.
 */
public enum UserStatus {
    PENDING_VERIFICATION,
    ACTIVE,
    SUSPENDED
}
