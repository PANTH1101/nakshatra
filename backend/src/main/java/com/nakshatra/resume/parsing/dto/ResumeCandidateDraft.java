package com.nakshatra.resume.parsing.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

/** Only structured fields may be persisted. This type has no raw document or model response field. */
public record ResumeCandidateDraft(
        String fullName, String email, String phone, String location, String summary,
        List<String> skills, List<Education> education, List<Experience> workExperience,
        List<Project> projects, List<Certification> certifications, List<Link> professionalLinks,
        @JsonInclude(JsonInclude.Include.NON_EMPTY) List<ResumeCandidateWarning> warnings) {

    public ResumeCandidateDraft {
        warnings = warnings == null ? List.of() : List.copyOf(warnings);
    }

    public record Education(String institution, String degree, String fieldOfStudy, String startDate, String endDate) {}
    public record Experience(String employer, String title, String startDate, String endDate, String description) {}
    public record Project(String name, String description, String url) {}
    public record Certification(String name, String issuer, String date) {}
    public record Link(String label, String url) {}

    public static ResumeCandidateDraft empty() {
        return new ResumeCandidateDraft(null, null, null, null, null, List.of(), List.of(), List.of(),
                List.of(), List.of(), List.of(), List.of());
    }

    @Override
    public String toString() {
        return "ResumeCandidateDraft";
    }
}
