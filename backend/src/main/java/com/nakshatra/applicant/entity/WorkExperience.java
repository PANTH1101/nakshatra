package com.nakshatra.applicant.entity;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;

@Embeddable
public record WorkExperience(
        @NotBlank @Size(max = 200) @Column(length = 200) String employer,
        @Size(max = 150) @Column(length = 150) String title,
        @Column(name = "start_date") LocalDate startDate,
        @Column(name = "end_date") LocalDate endDate,
        @Size(max = 2000) @Column(length = 2000) String description) {

    @JsonIgnore
    @AssertTrue(message = "End date must be on or after start date")
    public boolean isDateRangeValid() {
        return startDate == null || endDate == null || !endDate.isBefore(startDate);
    }
}
