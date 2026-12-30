package com.nakshatra.auth.service;

/**
 * Abstraction for authentication-related email delivery.
 */
public interface EmailService {

    /**
     * Sends an account verification email containing the one-time verification code.
     */
    void sendVerificationEmail(String toEmail, String verificationCode);

    /**
     * Sends a password-reset email containing the one-time raw reset token.
     */
    void sendPasswordResetEmail(String toEmail, String rawResetToken);

    void sendOfferUpdate(String recipient, java.net.URI dashboard);

    void sendInterviewUpdate(String recipient, java.net.URI dashboard);
}
