package com.nakshatra.applicant.entity;

import com.nakshatra.applicant.dto.ProfileData;
import com.nakshatra.applicant.dto.ProfileReviewChanges.Field;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.Table;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@Entity
@Table(name = "applicant_profiles", schema = "app")
public class ApplicantProfile {
    @Id
    @Column(name = "user_id", updatable = false)
    private UUID userId;

    @Column(nullable = false)
    private long revision;

    @Column(name = "full_name", length = 150)
    private String fullName;

    @Column(name = "phone_number", length = 16)
    private String phoneNumber;

    @Column(name = "headline", length = 200)
    private String headline;

    @Column(name = "summary", length = 4000)
    private String summary;

    @Column(name = "location", length = 200)
    private String location;

    @Column(name = "city", length = 100)
    private String city;

    @Column(name = "state", length = 100)
    private String state;

    @Column(name = "country", length = 100)
    private String country;

    @Column(name = "linkedin_url", length = 2048)
    private String linkedinUrl;

    @Column(name = "github_url", length = 2048)
    private String githubUrl;

    @Column(name = "portfolio_url", length = 2048)
    private String portfolioUrl;

    @ElementCollection
    @CollectionTable(name = "applicant_skills", schema = "app", joinColumns = @JoinColumn(name = "user_id"))
    @OrderColumn(name = "position")
    @Column(name = "skill", length = 80)
    private List<String> skills = new ArrayList<>();

    @ElementCollection
    @CollectionTable(name = "applicant_education", schema = "app", joinColumns = @JoinColumn(name = "user_id"))
    @OrderColumn(name = "position")
    private List<Education> education = new ArrayList<>();

    @ElementCollection
    @CollectionTable(name = "applicant_work_experience", schema = "app", joinColumns = @JoinColumn(name = "user_id"))
    @OrderColumn(name = "position")
    private List<WorkExperience> workExperience = new ArrayList<>();

    @ElementCollection
    @CollectionTable(name = "applicant_projects", schema = "app", joinColumns = @JoinColumn(name = "user_id"))
    @OrderColumn(name = "position")
    private List<Project> projects = new ArrayList<>();

    public void replace(ProfileData data) {
        revision++;
        fullName = data.fullName();
        phoneNumber = data.phoneNumber();
        headline = data.headline();
        summary = data.summary();
        location = data.location();
        city = data.city();
        state = data.state();
        country = data.country();
        linkedinUrl = data.linkedinUrl();
        githubUrl = data.githubUrl();
        portfolioUrl = data.portfolioUrl();
        skills.clear();
        skills.addAll(data.skills());
        education.clear();
        education.addAll(data.education());
        workExperience.clear();
        workExperience.addAll(data.workExperience());
        projects.clear();
        projects.addAll(data.projects());
    }

    public long revision() {
        return revision;
    }

    public void applyReview(Set<Field> selection, ProfileData validated) {
        for (Field field : selection) {
            switch (field) {
                case FULL_NAME -> fullName = validated.fullName();
                case PHONE_NUMBER -> phoneNumber = validated.phoneNumber();
                case LOCATION -> location = validated.location();
                case SUMMARY -> summary = validated.summary();
                case LINKEDIN_URL -> linkedinUrl = validated.linkedinUrl();
                case GITHUB_URL -> githubUrl = validated.githubUrl();
                case PORTFOLIO_URL -> portfolioUrl = validated.portfolioUrl();
                case SKILLS -> replaceItems(skills, validated.skills());
                case EDUCATION -> replaceItems(education, validated.education());
                case WORK_EXPERIENCE -> replaceItems(workExperience, validated.workExperience());
                case PROJECTS -> replaceItems(projects, validated.projects());
            }
        }
        revision++;
    }

    private static <T> void replaceItems(List<T> target, List<T> replacement) {
        target.clear();
        target.addAll(replacement);
    }

    public ProfileData data() {
        return new ProfileData(fullName, phoneNumber, headline, summary, location, city, state, country,
                linkedinUrl, githubUrl, portfolioUrl, List.copyOf(skills), List.copyOf(education),
                List.copyOf(workExperience), List.copyOf(projects));
    }
}
