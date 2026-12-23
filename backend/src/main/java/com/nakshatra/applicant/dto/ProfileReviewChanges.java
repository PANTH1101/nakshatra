package com.nakshatra.applicant.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.nakshatra.applicant.entity.Education;
import com.nakshatra.applicant.entity.Project;
import com.nakshatra.applicant.entity.WorkExperience;
import com.nakshatra.common.exception.InvalidRequestException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.Set;

/** A selection and an explicit value for each selected field. */
public record ProfileReviewChanges(@NotEmpty Set<@NotNull Field> selectedFields, @NotNull @Valid Values values) {
    public enum Field {
        FULL_NAME, PHONE_NUMBER, LOCATION, SUMMARY, SKILLS, EDUCATION, WORK_EXPERIENCE, PROJECTS,
        LINKEDIN_URL, GITHUB_URL, PORTFOLIO_URL;

        @JsonCreator
        public static Field fromJson(String value) {
            return Field.valueOf(value);
        }
    }

    public record Values(String fullName, String phoneNumber, String location, String summary,
            List<String> skills, List<Education> education, List<WorkExperience> workExperience,
            List<Project> projects, String linkedinUrl, String githubUrl, String portfolioUrl) {

        @JsonAnySetter
        public void rejectUnknownField(String field, Object value) {
            throw new IllegalArgumentException("Unsupported profile review field");
        }

        private Object value(Field field) {
            return switch (field) {
                case FULL_NAME -> fullName;
                case PHONE_NUMBER -> phoneNumber;
                case LOCATION -> location;
                case SUMMARY -> summary;
                case SKILLS -> skills;
                case EDUCATION -> education;
                case WORK_EXPERIENCE -> workExperience;
                case PROJECTS -> projects;
                case LINKEDIN_URL -> linkedinUrl;
                case GITHUB_URL -> githubUrl;
                case PORTFOLIO_URL -> portfolioUrl;
            };
        }
    }

    @JsonAnySetter
    public void rejectUnknownField(String field, Object value) {
        throw new IllegalArgumentException("Unsupported profile review property");
    }

    public ProfileData mergeInto(ProfileData current) {
        for (Field field : Field.values()) {
            Object value = values.value(field);
            if (selectedFields.contains(field)) {
                if (value == null || value instanceof String text && text.isBlank()) {
                    throw new InvalidRequestException("Provide a value for selected field " + field.name());
                }
            } else if (value != null) {
                throw new InvalidRequestException("Select field " + field.name() + " before submitting a value");
            }
        }

        return new ProfileData(
                choose(Field.FULL_NAME, values.fullName(), current.fullName()),
                choose(Field.PHONE_NUMBER, values.phoneNumber(), current.phoneNumber()),
                current.headline(),
                choose(Field.SUMMARY, values.summary(), current.summary()),
                choose(Field.LOCATION, values.location(), current.location()),
                current.city(), current.state(), current.country(),
                choose(Field.LINKEDIN_URL, values.linkedinUrl(), current.linkedinUrl()),
                choose(Field.GITHUB_URL, values.githubUrl(), current.githubUrl()),
                choose(Field.PORTFOLIO_URL, values.portfolioUrl(), current.portfolioUrl()),
                choose(Field.SKILLS, values.skills(), current.skills()),
                choose(Field.EDUCATION, values.education(), current.education()),
                choose(Field.WORK_EXPERIENCE, values.workExperience(), current.workExperience()),
                choose(Field.PROJECTS, values.projects(), current.projects()));
    }

    private <T> T choose(Field field, T submitted, T current) {
        return selectedFields.contains(field) ? submitted : current;
    }
}
