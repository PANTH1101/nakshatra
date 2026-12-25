package com.nakshatra.job.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.nakshatra.common.exception.InvalidRequestException;
import com.nakshatra.job.entity.EmploymentType;
import com.nakshatra.job.entity.SalaryPeriod;
import com.nakshatra.job.entity.WorkplaceType;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record JobWrite(
        @NotBlank @Size(max = 150) @JsonDeserialize(using = JobJson.Text.class) String title,
        @Size(max = 120) @JsonDeserialize(using = JobJson.Text.class) String companyDisplayName,
        @Size(max = 6000) @JsonDeserialize(using = JobJson.Text.class) String description,
        @Size(max = 4000) @JsonDeserialize(using = JobJson.Text.class) String responsibilities,
        @Size(max = 4000) @JsonDeserialize(using = JobJson.Text.class) String qualifications,
        @Size(max = 20) @JsonDeserialize(contentUsing = JobJson.Text.class) List<@NotBlank @Size(max = 80) String> requiredSkills,
        EmploymentType employmentType,
        WorkplaceType workplaceType,
        @Size(max = 160) @JsonDeserialize(using = JobJson.Text.class) String location,
        @Min(0) @Max(600) @JsonDeserialize(using = JobJson.IntegerValue.class) Integer minExperienceMonths,
        @Min(0) @Max(600) @JsonDeserialize(using = JobJson.IntegerValue.class) Integer maxExperienceMonths,
        @Valid Salary salary,
        @Min(1) @Max(1000) @JsonDeserialize(using = JobJson.IntegerValue.class) Integer vacancies,
        @JsonDeserialize(using = JobJson.Deadline.class) OffsetDateTime applicationDeadline,
        @Min(0)
        @JsonDeserialize(using = JobJson.RevisionValue.class) Long expectedRevision) {

    public JobWrite {
        title = normalize(title, false);
        companyDisplayName = normalize(companyDisplayName, false);
        description = normalize(description, true);
        responsibilities = normalize(responsibilities, true);
        qualifications = normalize(qualifications, true);
        location = normalize(location, false);
        requiredSkills = requiredSkills == null ? List.of() : requiredSkills.stream()
                .map(skill -> normalize(skill, false)).toList();
    }

    @JsonAnySetter
    public void rejectUnknownField(String key, Object ignored) {
        throw new IllegalArgumentException("Unsupported job field");
    }

    public static String normalize(String value, boolean multiline) {
        if (value == null) return null;
        if (value.codePoints().anyMatch(c -> Character.isISOControl(c)
                && !(multiline && (c == '\r' || c == '\n' || c == '\t')))) {
            throw new InvalidRequestException("Job text contains a disallowed control character");
        }
        String trimmed = value.strip();
        return trimmed.isEmpty() ? null : trimmed;
    }

    public record Salary(
            @NotNull @Positive @Digits(integer = 10, fraction = 2)
            @JsonDeserialize(using = JobJson.DecimalValue.class) BigDecimal min,
            @NotNull @Positive @Digits(integer = 10, fraction = 2)
            @JsonDeserialize(using = JobJson.DecimalValue.class) BigDecimal max,
            @NotNull @Pattern(regexp = "[A-Z]{3}") String currency,
            @NotNull SalaryPeriod period) {
        @JsonAnySetter
        public void rejectUnknownField(String key, Object ignored) {
            throw new IllegalArgumentException("Unsupported salary field");
        }
    }

    public record Revision(@NotNull @Min(0)
                           @JsonDeserialize(using = JobJson.RevisionValue.class) Long expectedRevision) {
        @JsonAnySetter
        public void rejectUnknownField(String key, Object ignored) {
            throw new IllegalArgumentException("Unsupported revision field");
        }
    }
}
