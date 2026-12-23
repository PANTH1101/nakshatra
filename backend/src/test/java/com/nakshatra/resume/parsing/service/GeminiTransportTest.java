package com.nakshatra.resume.parsing.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class GeminiTransportTest {
    @Test
    void parsesDeltaSecondsAndHttpDateWithoutHonoringAnUnboundedWait() {
        var now = Instant.parse("2025-01-01T00:00:00Z");
        assertThat(GeminiTransport.retryAfter("9", now)).isEqualTo(Duration.ofSeconds(9));
        assertThat(GeminiTransport.retryAfter("Wed, 1 Jan 2025 00:00:23 GMT", now)).isEqualTo(Duration.ofSeconds(23));
        assertThat(GeminiTransport.retryAfter("Tue, 31 Dec 2024 23:59:59 GMT", now)).isZero();
        assertThat(GeminiTransport.retryAfter("not-a-date", now)).isNull();
        var sentinel = GeminiTransport.MAX_RETRY_AFTER.plusSeconds(1);
        assertThat(GeminiTransport.retryAfter("9999", now)).isEqualTo(sentinel);
        assertThat(GeminiTransport.retryAfter("9999999999999999999999", now)).isEqualTo(sentinel);
    }
}
