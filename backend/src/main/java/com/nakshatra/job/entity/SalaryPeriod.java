package com.nakshatra.job.entity;

import com.fasterxml.jackson.annotation.JsonCreator;

public enum SalaryPeriod {
    HOURLY, MONTHLY, ANNUAL;

    @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
    public static SalaryPeriod parse(String value) {
        return valueOf(value);
    }
}
