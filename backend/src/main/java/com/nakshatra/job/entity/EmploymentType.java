package com.nakshatra.job.entity;

import com.fasterxml.jackson.annotation.JsonCreator;

public enum EmploymentType {
    FULL_TIME, PART_TIME, CONTRACT, INTERNSHIP, TEMPORARY;

    @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
    public static EmploymentType parse(String value) {
        return valueOf(value);
    }
}
