package com.nakshatra.resume.parsing.service;

import java.util.List;

/** The strictly typed wire shape. Date strings are interpreted only after decoding. */
record ProviderResumeDraft(String fullName, String phoneNumber, String location, String summary,
        String linkedinUrl, String githubUrl, String portfolioUrl, List<String> skills,
        List<Education> education, List<Experience> workExperience, List<Project> projects) {

    record Education(String institution, String degree, String fieldOfStudy, String startDate, String endDate) {}
    record Experience(String employer, String title, String startDate, String endDate, String description) {}
    record Project(String name, String description, String url) {}
}
