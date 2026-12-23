package com.nakshatra.applicant.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.nakshatra.applicant.entity.Education;
import com.nakshatra.applicant.entity.Project;
import com.nakshatra.applicant.entity.WorkExperience;
import com.nakshatra.applicant.validation.WebUrl;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;

/** The editable representation has no ownership or server-managed fields. */
public record ProfileData(
        @Size(max = 150) String fullName,
        @Pattern(regexp = "[+]?[0-9]{7,15}", message = "Use 7 to 15 digits with an optional leading +") String phoneNumber,
        @Size(max = 200) String headline,
        @Size(max = 4000) String summary,
        @Size(max = 200) String location,
        @Size(max = 100) String city,
        @Size(max = 100) String state,
        @Size(max = 100) String country,
        @WebUrl String linkedinUrl,
        @WebUrl String githubUrl,
        @WebUrl String portfolioUrl,
        @Size(max = 100) List<@NotBlank @Size(max = 80) String> skills,
        @Size(max = 50) List<@NotNull @Valid Education> education,
        @Size(max = 50) List<@NotNull @Valid WorkExperience> workExperience,
        @Size(max = 50) List<@NotNull @Valid Project> projects) {

    public ProfileData {
        skills = skills == null ? List.of() : skills;
        education = education == null ? List.of() : education;
        workExperience = workExperience == null ? List.of() : workExperience;
        projects = projects == null ? List.of() : projects;
    }

    // Reject unknown fields, including attempts to submit a different owner on full replacement.
    @JsonAnySetter
    public void rejectUnknownField(String key, Object value) {
        throw new IllegalArgumentException("Unsupported profile field");
    }
}
