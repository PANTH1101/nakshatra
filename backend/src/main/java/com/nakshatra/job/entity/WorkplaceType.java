package com.nakshatra.job.entity;

import com.fasterxml.jackson.annotation.JsonCreator;

public enum WorkplaceType {
    ON_SITE, HYBRID, REMOTE;

    @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
    public static WorkplaceType parse(String value) {
        return valueOf(value);
    }
}
