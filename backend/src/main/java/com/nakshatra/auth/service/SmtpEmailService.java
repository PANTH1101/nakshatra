package com.nakshatra.auth.service;

import jakarta.mail.MessagingException;
import jakarta.mail.internet.InternetAddress;
import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.mail.MailException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;

/**
 * SMTP-backed {@link EmailService} implementation using Spring's {@link JavaMailSender}.
 */
public class SmtpEmailService implements EmailService {

    private static final Logger log = LoggerFactory.getLogger(SmtpEmailService.class);

    private final JavaMailSender mailSender;
    private final String fromAddress;
    private final String fromName;
    private final String verificationBaseUrl;
    private final String passwordResetBaseUrl;

    public SmtpEmailService(
            JavaMailSender mailSender,
            String fromAddress,
            String fromName,
            String verificationBaseUrl,
            String passwordResetBaseUrl) {
        this.mailSender = Objects.requireNonNull(mailSender, "mailSender must not be null");
        this.fromAddress = Objects.requireNonNull(fromAddress, "fromAddress must not be null");
        this.fromName = Objects.requireNonNull(fromName, "fromName must not be null");
        this.verificationBaseUrl = Objects.requireNonNull(verificationBaseUrl, "verificationBaseUrl must not be null");
        this.passwordResetBaseUrl = Objects.requireNonNull(
                passwordResetBaseUrl, "passwordResetBaseUrl must not be null");
    }

    @Override
    public void sendVerificationEmail(String toEmail, String rawVerificationToken) {
        var verificationUrl = verificationBaseUrl + "?token="
                + URLEncoder.encode(rawVerificationToken, StandardCharsets.UTF_8);
        sendPlainTextEmail(
                toEmail,
                "Verify your Nakshatra account",
                """
                        Welcome to Nakshatra!

                        Please verify your email address by opening the link below within 24 hours:
                        %s

                        If you did not create this account, you can safely ignore this email.
                        """.formatted(verificationUrl),
                "Dispatched verification email",
                "Failed to send verification email");
    }

    @Override
    public void sendPasswordResetEmail(String toEmail, String rawResetToken) {
        var resetUrl = passwordResetBaseUrl + "?token="
                + URLEncoder.encode(rawResetToken, StandardCharsets.UTF_8);
        sendPlainTextEmail(
                toEmail,
                "Reset your Nakshatra password",
                """
                        We received a request to reset your Nakshatra password.

                        Please open the link below within 30 minutes to choose a new password:
                        %s

                        If you did not request a password reset, you can safely ignore this email.
                        """.formatted(resetUrl),
                "Dispatched password-reset email",
                "Failed to send password-reset email");
    }

    private void sendPlainTextEmail(
            String toEmail,
            String subject,
            String body,
            String successLogMessage,
            String errorMessage) {
        var message = mailSender.createMimeMessage();
        try {
            var helper = new MimeMessageHelper(message, false, StandardCharsets.UTF_8.name());
            helper.setFrom(new InternetAddress(fromAddress, fromName, StandardCharsets.UTF_8.name()));
            helper.setTo(toEmail);
            helper.setSubject(subject);
            helper.setText(body, false);
            mailSender.send(message);
            log.info(successLogMessage);
        } catch (MailException | MessagingException | UnsupportedEncodingException exception) {
            log.error("SMTP email delivery failed ({})", exception.getClass().getSimpleName());
            throw new IllegalStateException(errorMessage);
        }
    }
}
