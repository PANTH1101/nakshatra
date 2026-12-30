package com.nakshatra.auth.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Fallback {@link EmailService} used when SMTP ({@code JavaMailSender}) is not configured.
 */
public class LoggingEmailService implements EmailService {

    private static final Logger log = LoggerFactory.getLogger(LoggingEmailService.class);

    @Override
    public void sendVerificationEmail(String toEmail, String verificationCode) {
        log.info("SMTP is not configured; skipping verification email dispatch");
    }

    @Override
    public void sendPasswordResetEmail(String toEmail, String rawResetToken) {
        log.info("SMTP is not configured; skipping password-reset email dispatch");
    }

    @Override
    public void sendOfferUpdate(String recipient, java.net.URI dashboard) {
        log.info("SMTP unavailable. Offer email skipped");
    }

    @Override
    public void sendInterviewUpdate(String recipient, java.net.URI dashboard) {
        log.info("SMTP unavailable. Interview email skipped");
    }
}
