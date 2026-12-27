package com.nakshatra.application.dto;

import com.nakshatra.applicant.dto.ProfileData;
import com.nakshatra.job.dto.JobWrite;
import com.nakshatra.job.entity.EmploymentType;
import com.nakshatra.job.entity.Job;
import com.nakshatra.job.entity.WorkplaceType;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

public final class SubmissionSnapshot {
    private SubmissionSnapshot() {}

    public record Employment(String employer, String title, String description, LocalDate startDate, LocalDate endDate) {}
    public record Study(String institution, String degree, String fieldOfStudy, LocalDate startDate, LocalDate endDate) {}
    public record ProjectEntry(String name, String description, String url) {}

    public record Applicant(String fullName, String headline, String summary, List<String> skills,
                            List<Employment> workExperience, List<Study> education, List<ProjectEntry> projects,
                            String linkedinUrl, String githubUrl, String portfolioUrl) {
        public static Applicant capture(ProfileData data) {
            return new Applicant(data.fullName(), data.headline(), data.summary(), data.skills(),
                    data.workExperience().stream().map(w -> new Employment(w.employer(), w.title(), w.description(),
                            w.startDate(), w.endDate())).toList(),
                    data.education().stream().map(e -> new Study(e.institution(), e.degree(), e.fieldOfStudy(),
                            e.startDate(), e.endDate())).toList(),
                    data.projects().stream().map(p -> new ProjectEntry(p.name(), p.description(), p.url())).toList(),
                    data.linkedinUrl(), data.githubUrl(), data.portfolioUrl());
        }
    }

    public record Listing(String title, String companyDisplayName, String description, String responsibilities,
                          String qualifications, List<String> requiredSkills, EmploymentType employmentType,
                          WorkplaceType workplaceType, String location, Integer minExperienceMonths,
                          Integer maxExperienceMonths, JobWrite.Salary salary, Integer vacancies,
                          OffsetDateTime applicationDeadline, OffsetDateTime publishedAt) {
        public static Listing capture(Job job) {
            var data = job.fields();
            return new Listing(data.title(), data.companyDisplayName(), data.description(), data.responsibilities(),
                    data.qualifications(), data.requiredSkills(), data.employmentType(), data.workplaceType(),
                    data.location(), data.minExperienceMonths(), data.maxExperienceMonths(), data.salary(),
                    data.vacancies(), data.applicationDeadline(), job.publishedAt());
        }
    }
}
