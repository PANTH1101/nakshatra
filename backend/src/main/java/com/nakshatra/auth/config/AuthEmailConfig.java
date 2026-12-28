package com.nakshatra.auth.config;

import com.nakshatra.auth.service.EmailService;
import com.nakshatra.auth.service.LoggingEmailService;
import com.nakshatra.auth.service.SmtpEmailService;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.JavaMailSenderImpl;

/**
 * Configures {@link EmailService} using SMTP when {@link JavaMailSender} is available,
 * falling back to {@link LoggingEmailService} otherwise.
 */
@Configuration
public class AuthEmailConfig {

    // Keep account-dependent hashing and SMTP latency off the public resend response path.
    @Bean(destroyMethod = "close")
    public ThreadPoolExecutor verificationResends() {
        var pool = new ThreadPoolExecutor(2, 2, 30, TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(32), Thread.ofPlatform().name("verification-resend-", 0).factory());
        pool.allowCoreThreadTimeOut(true);
        return pool;
    }

    @Bean
    public EmailService emailService(
            ObjectProvider<JavaMailSender> mailSenderProvider,
            @Value("${app.mail.from:no-reply@nakshatra.local}") String fromAddress,
            @Value("${app.mail.from-name:Nakshatra}") String fromName,
            @Value("${app.mail.password-reset-base-url:http://localhost:8080/api/v1/auth/reset-password}") String passwordResetBaseUrl) {
        JavaMailSender mailSender = mailSenderProvider.getIfAvailable();
        if (mailSender instanceof JavaMailSenderImpl impl
                && (impl.getHost() == null || impl.getHost().isBlank())) {
            return new LoggingEmailService();
        }
        if (mailSender != null) {
            return new SmtpEmailService(
                    mailSender, fromAddress, fromName, passwordResetBaseUrl);
        }
        return new LoggingEmailService();
    }
}
