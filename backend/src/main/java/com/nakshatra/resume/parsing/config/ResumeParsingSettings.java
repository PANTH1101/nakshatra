package com.nakshatra.resume.parsing.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("app.resume.parsing")
public record ResumeParsingSettings(
        @DefaultValue("24h") Duration draftTtl,
        @DefaultValue("2m") Duration leaseDuration,
        @DefaultValue("5s") Duration retryDelay,
        @DefaultValue("3") int maxAttempts,
        @DefaultValue("disabled") Provider provider) {

    public enum Provider { DISABLED, FIXTURE, GEMINI }

    public ResumeParsingSettings {
        checkDuration(draftTtl, Duration.ofDays(7), "draft-ttl");
        checkDuration(leaseDuration, Duration.ofMinutes(30), "lease-duration");
        checkDuration(retryDelay, Duration.ofMinutes(5), "retry-delay");
        if (maxAttempts < 1 || maxAttempts > 10) {
            throw new IllegalArgumentException("Resume parsing max-attempts must be between 1 and 10");
        }
    }

    private static void checkDuration(Duration value, Duration max, String name) {
        if (value.compareTo(Duration.ofMillis(1)) < 0 || value.compareTo(max) > 0) {
            throw new IllegalArgumentException("Invalid resume parsing " + name);
        }
    }
}
