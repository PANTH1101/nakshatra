package com.nakshatra.auth.service;

import jakarta.mail.MessagingException;
import jakarta.mail.internet.InternetAddress;
import java.io.UnsupportedEncodingException;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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

    public SmtpEmailService(
            JavaMailSender mailSender,
            String fromAddress,
            String fromName,
            String verificationBaseUrl) {
        this.mailSender = Objects.requireNonNull(mailSender, "mailSender must not be null");
        this.fromAddress = Objects.requireNonNull(fromAddress, "fromAddress must not be null");
        this.fromName = Objects.requireNonNull(fromName, "fromName must not be null");
        this.verificationBaseUrl = Objects.requireNonNull(verificationBaseUrl, "verificationBaseUrl must not be null");
    }

    @Override
    public void sendVerificationEmail(String toEmail, String rawVerificationToken) {
        var verificationUrl = verificationBaseUrl + "?token=" + rawVerificationToken;
        var message = mailSender.createMimeMessage();
        try {
            var helper = new MimeMessageHelper(message, false, StandardCharsets.UTF_8.name());
            helper.setFrom(new InternetAddress(fromAddress, fromName, StandardCharsets.UTF_8.name()));
            helper.setTo(toEmail);
            helper.setSubject("Verify your Nakshatra account");
            helper.setText("""
                    Welcome to Nakshatra!

                    Please verify your email address by opening the link below within 24 hours:
                    %s

                    If you did not create this account, you can safely ignore this email.
                    """.formatted(verificationUrl), false);
            mailSender.send(message);
            log.info("Dispatched verification email");
        } catch (MessagingException | UnsupportedEncodingException exception) {
            throw new IllegalStateException("Failed to send verification email", exception);
        }
    }
}
