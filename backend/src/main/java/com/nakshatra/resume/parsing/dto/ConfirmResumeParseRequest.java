package com.nakshatra.resume.parsing.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.nakshatra.applicant.dto.ProfileReviewChanges;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;

public record ConfirmResumeParseRequest(@NotNull @PositiveOrZero Long expectedProfileRevision,
        @NotNull @Valid ProfileReviewChanges changes) {

    @JsonAnySetter
    public void rejectUnknownField(String field, Object value) {
        throw new IllegalArgumentException("Unsupported confirmation property");
    }
}
