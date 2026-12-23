package com.nakshatra.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.nakshatra.auth.config.AuthEmailConfig;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import java.util.Properties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.JavaMailSenderImpl;

@ExtendWith(OutputCaptureExtension.class)
class SmtpEmailServiceTest {

    @Test
    @SuppressWarnings("unchecked")
    void authEmailConfigSelectsSmtpWhenJavaMailSenderIsAvailable() {
        var config = new AuthEmailConfig();
        ObjectProvider<JavaMailSender> presentProvider = mock(ObjectProvider.class);
        when(presentProvider.getIfAvailable()).thenReturn(mock(JavaMailSender.class));

        EmailService smtpSelected = config.emailService(
                presentProvider,
                "sender@gmail.com",
                "Nakshatra",
                "http://localhost:5173/verify-email",
                "http://localhost:5173/reset-password");
        assertThat(smtpSelected).isInstanceOf(SmtpEmailService.class);

        ObjectProvider<JavaMailSender> emptyProvider = mock(ObjectProvider.class);
        when(emptyProvider.getIfAvailable()).thenReturn(null);

        EmailService fallbackSelected = config.emailService(
                emptyProvider,
                "sender@gmail.com",
                "Nakshatra",
                "http://localhost:5173/verify-email",
                "http://localhost:5173/reset-password");
        assertThat(fallbackSelected).isInstanceOf(LoggingEmailService.class);

        ObjectProvider<JavaMailSender> blankHostProvider = mock(ObjectProvider.class);
        when(blankHostProvider.getIfAvailable()).thenReturn(new JavaMailSenderImpl());
        EmailService blankHostFallback = config.emailService(
                blankHostProvider,
                "sender@gmail.com",
                "Nakshatra",
                "http://localhost:5173/verify-email",
                "http://localhost:5173/reset-password");
        assertThat(blankHostFallback).isInstanceOf(LoggingEmailService.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"http://localhost:5173", "http://192.0.2.10:5173"})
    void dispatchesVerificationEmailWithFrontendLinkAndAuthenticatedSender(String frontendOrigin) throws Exception {
        JavaMailSender mailSender = mock(JavaMailSender.class);
        var mimeMessage = new MimeMessage(Session.getInstance(new Properties()));
        when(mailSender.createMimeMessage()).thenReturn(mimeMessage);

        var service = new SmtpEmailService(
                mailSender,
                "sender@gmail.com",
                "Nakshatra",
                frontendOrigin + "/verify-email",
                "http://localhost:5173/reset-password");

        service.sendVerificationEmail("applicant@example.com", "raw-token+123");

        verify(mailSender).send(mimeMessage);
        assertThat(mimeMessage.getFrom()[0].toString()).contains("sender@gmail.com");
        assertThat(mimeMessage.getAllRecipients()[0].toString()).isEqualTo("applicant@example.com");
        assertThat(mimeMessage.getSubject()).isEqualTo("Verify your Nakshatra account");
        assertThat(mimeMessage.getContent().toString())
                .contains(frontendOrigin + "/verify-email?token=raw-token%2B123");
    }

    @Test
    void logsSmtpFailureSafelyWithoutExposingTokenOrCredentials(CapturedOutput output) {
        JavaMailSender mailSender = mock(JavaMailSender.class);
        var mimeMessage = new MimeMessage(Session.getInstance(new Properties()));
        when(mailSender.createMimeMessage()).thenReturn(mimeMessage);
        doThrow(new MailSendException("SMTP auth failed for secret-app-password"))
                .when(mailSender)
                .send(mimeMessage);

        var service = new SmtpEmailService(
                mailSender,
                "sender@gmail.com",
                "Nakshatra",
                "http://localhost:5173/verify-email",
                "http://localhost:5173/reset-password");

        assertThatThrownBy(() -> service.sendVerificationEmail("applicant@example.com", "secret-raw-token"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Failed to send verification email");

        assertThat(output.getAll()).contains("SMTP email delivery failed (MailSendException)");
        assertThat(output.getAll()).doesNotContain("secret-raw-token");
        assertThat(output.getAll()).doesNotContain("secret-app-password");
    }
}
