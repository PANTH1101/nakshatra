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
    private final String passwordResetBaseUrl;

    public SmtpEmailService(
            JavaMailSender mailSender,
            String fromAddress,
            String fromName,
            String passwordResetBaseUrl) {
        this.mailSender = Objects.requireNonNull(mailSender, "mailSender must not be null");
        this.fromAddress = Objects.requireNonNull(fromAddress, "fromAddress must not be null");
        this.fromName = Objects.requireNonNull(fromName, "fromName must not be null");
        this.passwordResetBaseUrl = Objects.requireNonNull(
                passwordResetBaseUrl, "passwordResetBaseUrl must not be null");
    }

    @Override
    public void sendVerificationEmail(String toEmail, String verificationCode) {
        sendPlainTextEmail(
                toEmail,
                "Verify your Nakshatra account",
                """
                        Welcome to Nakshatra!

                        Your email verification code is: %s

                        Enter this code on the Nakshatra verification page where you signed up.
                        The code expires in 10 minutes and can be used once.

                        If you did not create this account, you can safely ignore this email.
                        """.formatted(verificationCode),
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

    @Override
    public void sendOfferUpdate(String recipient, java.net.URI dashboard) {
        sendPlainTextEmail(recipient, "Offer update from Nakshatra",
                "Sign in to Nakshatra to review your offer update.\n\n" + dashboard,
                "Dispatched offer email", "Offer email unavailable");
    }

    @Override
    public void sendInterviewUpdate(String recipient, java.net.URI dashboard) {
        sendPlainTextEmail(recipient, "Interview update from Nakshatra",
                "Your interview has changed. Sign in to Nakshatra to review the latest details.\n\n" + dashboard,
                "Dispatched interview email", "Interview email unavailable");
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
