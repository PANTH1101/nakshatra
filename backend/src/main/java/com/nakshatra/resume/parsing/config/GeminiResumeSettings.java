package com.nakshatra.resume.parsing.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("app.resume.parsing.gemini")
public record GeminiResumeSettings(
        @DefaultValue("gemini-3.1-flash-lite") String model,
        @DefaultValue("25s") Duration timeout,
        @DefaultValue("40000") int maxInputCharacters,
        @DefaultValue("32768") int maxOutputBytes,
        @DefaultValue("4096") int maxOutputTokens,
        @DefaultValue("1") int maxConcurrentRequests,
        @DefaultValue("0.1") double temperature) {

    public GeminiResumeSettings {
        if (model == null || !model.matches("gemini-[A-Za-z0-9][A-Za-z0-9.-]{0,90}")) {
            throw new IllegalArgumentException("Invalid GEMINI_MODEL");
        }
        if (timeout.compareTo(Duration.ofSeconds(1)) < 0 || timeout.compareTo(Duration.ofSeconds(60)) > 0
                || maxInputCharacters < 1 || maxInputCharacters > 100000
                || maxOutputBytes < 1024 || maxOutputBytes > 131072
                || maxOutputTokens < 256 || maxOutputTokens > 16384
                || maxConcurrentRequests < 1 || maxConcurrentRequests > 8
                || !Double.isFinite(temperature) || temperature < 0 || temperature > 0.3) {
            throw new IllegalArgumentException("Invalid Gemini resume parsing resource limits");
        }
    }
}
