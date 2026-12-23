package com.nakshatra.resume.parsing.dto;

import java.util.Arrays;

/** Review metadata contains only fixed field and constraint identifiers. */
public record ResumeCandidateWarning(Field field, Action action, Constraint constraint) {
    public enum Action { FIELD_OMITTED, ENTRY_OMITTED, HTTPS_ADDED, PHONE_EXTENSION_OMITTED }

    public enum Constraint {
        REQUIRED, LENGTH, WEB_URL, PHONE_FORMAT, DATE_FORMAT, DATE_ORDER, COLLECTION_LIMIT,
        NULL_ENTRY, EMPTY_DRAFT, PROFILE_CONSTRAINT, RESPONSE_SIZE, RESPONSE_SHAPE, FINISH_REASON, TRANSPORT
    }

    public enum Field {
        DRAFT("draft"), FULL_NAME("fullName"), PHONE_NUMBER("phoneNumber"), LOCATION("location"),
        SUMMARY("summary"), LINKEDIN_URL("linkedinUrl"), GITHUB_URL("githubUrl"), PORTFOLIO_URL("portfolioUrl"),
        SKILLS("skills"), EDUCATION("education"), INSTITUTION("education[].institution"),
        DEGREE("education[].degree"), FIELD_OF_STUDY("education[].fieldOfStudy"),
        EDUCATION_START_DATE("education[].startDate"), EDUCATION_END_DATE("education[].endDate"),
        WORK_EXPERIENCE("workExperience"), EMPLOYER("workExperience[].employer"),
        TITLE("workExperience[].title"), WORK_DESCRIPTION("workExperience[].description"),
        WORK_START_DATE("workExperience[].startDate"), WORK_END_DATE("workExperience[].endDate"),
        PROJECTS("projects"), PROJECT_NAME("projects[].name"), PROJECT_DESCRIPTION("projects[].description"),
        PROJECT_URL("projects[].url");

        private final String path;

        Field(String path) {
            this.path = path;
        }

        public String path() {
            return path;
        }

        public static Field fromPath(String path) {
            return Arrays.stream(values()).filter(field -> field.path.equals(path)).findFirst().orElse(DRAFT);
        }
    }
}
