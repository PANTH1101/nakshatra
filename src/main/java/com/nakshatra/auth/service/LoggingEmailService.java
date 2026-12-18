package com.nakshatra.auth.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Fallback {@link EmailService} used when SMTP ({@code JavaMailSender}) is not configured.
 */
public class LoggingEmailService implements EmailService {

    private static final Logger log = LoggerFactory.getLogger(LoggingEmailService.class);

    @Override
    public void sendVerificationEmail(String toEmail, String rawVerificationToken) {
        log.info("SMTP is not configured; skipping verification email dispatch");
    }
}
