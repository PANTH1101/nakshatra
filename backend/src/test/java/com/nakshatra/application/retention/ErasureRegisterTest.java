package com.nakshatra.application.retention;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import org.junit.jupiter.api.Test;

class ErasureRegisterTest {
    @Test
    void databaseMicrosecondAtDeadlineIsAlreadyExpired() {
        var expiry = Instant.parse("2026-12-31T23:59:59Z");
        assertThat(ErasureRegister.withinWindow(expiry.minusNanos(1000), expiry)).isTrue();
        assertThat(ErasureRegister.withinWindow(expiry, expiry)).isFalse();
        assertThat(ErasureRegister.withinWindow(expiry.plusNanos(1000), expiry)).isFalse();
    }
}
