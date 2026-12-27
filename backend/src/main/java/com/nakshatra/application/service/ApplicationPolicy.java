package com.nakshatra.application.service;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("app.application.retention")
public record ApplicationPolicy(@DefaultValue("90") int eventDays,
                                @DefaultValue("365") int maxDays) {
    public ApplicationPolicy {
        if (eventDays < 1 || maxDays < eventDays || maxDays > 365) {
            throw new IllegalArgumentException("Require 1 <= event-days <= max-days <= 365");
        }
    }
}
