package com.nakshatra.auth.service;

/**
 * Abstraction for authentication-related email delivery.
 */
public interface EmailService {

    /**
     * Sends an account verification email containing the one-time raw verification token.
     */
    void sendVerificationEmail(String toEmail, String rawVerificationToken);
}
