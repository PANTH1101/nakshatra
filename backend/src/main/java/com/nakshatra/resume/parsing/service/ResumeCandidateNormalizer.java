package com.nakshatra.resume.parsing.service;

import static com.nakshatra.resume.parsing.dto.ResumeCandidateWarning.Action.*;
import static com.nakshatra.resume.parsing.dto.ResumeCandidateWarning.Constraint.*;
import static com.nakshatra.resume.parsing.dto.ResumeCandidateWarning.Field.*;

import com.nakshatra.applicant.dto.ProfileData;
import com.nakshatra.applicant.entity.Education;
import com.nakshatra.applicant.entity.Project;
import com.nakshatra.applicant.entity.WorkExperience;
import com.nakshatra.resume.parsing.dto.ResumeCandidateDraft;
import com.nakshatra.resume.parsing.dto.ResumeCandidateWarning;
import com.nakshatra.resume.parsing.dto.ResumeCandidateWarning.Action;
import com.nakshatra.resume.parsing.dto.ResumeCandidateWarning.Constraint;
import com.nakshatra.resume.parsing.dto.ResumeCandidateWarning.Field;
import jakarta.validation.Validator;
import java.net.URI;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;

final class ResumeCandidateNormalizer {
    private static final Pattern WEB_HOST = Pattern.compile(
            "(?i)(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\\.)+(?:[a-z]{2,63}|xn--[a-z0-9-]{2,59})");
    private static final Pattern PHONE_EXTENSION = Pattern.compile("(?i)^(.+?)[\\s.;-]*(?:ext(?:ension)?\\.?|x|#)[ \\t:=-]*[0-9]{1,10}$");
    private static final Pattern OPTIONAL_TRUNK_ZERO = Pattern.compile("(?U)\\(\\s*0\\s*\\)");
    private static final Pattern ISO_DATE = Pattern.compile("[0-9]{4}-[0-9]{2}-[0-9]{2}");
    private static final Pattern EDGE_WHITESPACE = Pattern.compile("(?U)^\\s+|\\s+$");

    private final Validator validator;

    ResumeCandidateNormalizer(Validator validator) {
        this.validator = validator;
    }

    ResumeCandidateDraft normalize(ProviderResumeDraft input) {
        Set<ResumeCandidateWarning> warnings = new LinkedHashSet<>();
        var profile = new ProfileData(
                optionalText(ProfileData.class, "fullName", clean(input.fullName()), FULL_NAME, warnings),
                phone(input.phoneNumber(), warnings), null,
                optionalText(ProfileData.class, "summary", paragraph(input.summary()), SUMMARY, warnings),
                optionalText(ProfileData.class, "location", clean(input.location()), LOCATION, warnings), null, null, null,
                url(input.linkedinUrl(), LINKEDIN_URL, warnings), url(input.githubUrl(), GITHUB_URL, warnings),
                url(input.portfolioUrl(), PORTFOLIO_URL, warnings), skills(input.skills(), warnings),
                bounded(input.education(), 50, EDUCATION).stream().map(row -> education(row, warnings)).filter(Objects::nonNull).toList(),
                bounded(input.workExperience(), 50, WORK_EXPERIENCE).stream().map(row -> experience(row, warnings)).filter(Objects::nonNull).toList(),
                bounded(input.projects(), 50, PROJECTS).stream().map(row -> project(row, warnings)).filter(Objects::nonNull).toList());

        var violations = validator.validate(profile);
        if (!violations.isEmpty()) {
            String path = violations.stream().map(v -> v.getPropertyPath().toString()).sorted().findFirst().orElse("");
            throw ResumeGenerationException.invalid(ResumeGenerationException.Stage.VALIDATION,
                    Field.fromPath(path.replaceAll("\\[\\d+\\]", "[]")), PROFILE_CONSTRAINT, "STOP");
        }

        var links = Stream.of(link("LinkedIn", profile.linkedinUrl()), link("GitHub", profile.githubUrl()),
                link("Portfolio", profile.portfolioUrl())).filter(Objects::nonNull).toList();
        if (Stream.of(profile.fullName(), profile.phoneNumber(), profile.location(), profile.summary()).allMatch(Objects::isNull)
                && profile.skills().isEmpty() && profile.education().isEmpty()
                && profile.workExperience().isEmpty() && profile.projects().isEmpty() && links.isEmpty()) {
            var primary = warnings.stream().findFirst().orElse(null);
            throw primary == null
                    ? ResumeGenerationException.invalid(ResumeGenerationException.Stage.VALIDATION, DRAFT, EMPTY_DRAFT, "STOP")
                    : ResumeGenerationException.invalid(ResumeGenerationException.Stage.NORMALIZATION,
                            primary.field(), primary.constraint(), "STOP");
        }
        return new ResumeCandidateDraft(profile.fullName(), null, profile.phoneNumber(), profile.location(),
                profile.summary(), profile.skills(),
                profile.education().stream().map(e -> new ResumeCandidateDraft.Education(e.institution(),
                        e.degree(), e.fieldOfStudy(), dateText(e.startDate()), dateText(e.endDate()))).toList(),
                profile.workExperience().stream().map(e -> new ResumeCandidateDraft.Experience(e.employer(),
                        e.title(), dateText(e.startDate()), dateText(e.endDate()), e.description())).toList(),
                profile.projects().stream().map(p -> new ResumeCandidateDraft.Project(p.name(), p.description(), p.url())).toList(),
                List.of(), links, List.copyOf(warnings));
    }

    private List<String> skills(List<String> values, Set<ResumeCandidateWarning> warnings) {
        var unique = new LinkedHashMap<String, String>();
        for (String value : bounded(values, 100, SKILLS)) {
            String skill = clean(value);
            if (skill == null || skill.length() > 80) {
                warn(warnings, SKILLS, ENTRY_OMITTED, skill == null ? REQUIRED : LENGTH);
            } else {
                unique.putIfAbsent(skill.toLowerCase(Locale.ROOT), skill);
            }
        }
        return List.copyOf(unique.values());
    }

    private Education education(ProviderResumeDraft.Education row, Set<ResumeCandidateWarning> warnings) {
        String institution = entryName(Education.class, "institution", row.institution(), INSTITUTION, warnings);
        if (institution == null) return null;
        var dates = dates(row.startDate(), row.endDate(), EDUCATION_START_DATE, EDUCATION_END_DATE, warnings);
        return new Education(institution, optionalText(Education.class, "degree", clean(row.degree()), DEGREE, warnings),
                optionalText(Education.class, "fieldOfStudy", clean(row.fieldOfStudy()), FIELD_OF_STUDY, warnings),
                dates.start(), dates.end());
    }

    private WorkExperience experience(ProviderResumeDraft.Experience row, Set<ResumeCandidateWarning> warnings) {
        String employer = entryName(WorkExperience.class, "employer", row.employer(), EMPLOYER, warnings);
        if (employer == null) return null;
        var dates = dates(row.startDate(), row.endDate(), WORK_START_DATE, WORK_END_DATE, warnings);
        return new WorkExperience(employer, optionalText(WorkExperience.class, "title", clean(row.title()), TITLE, warnings),
                dates.start(), dates.end(), optionalText(WorkExperience.class, "description",
                        paragraph(row.description()), WORK_DESCRIPTION, warnings));
    }

    private Project project(ProviderResumeDraft.Project row, Set<ResumeCandidateWarning> warnings) {
        String name = entryName(Project.class, "name", row.name(), PROJECT_NAME, warnings);
        if (name == null) return null;
        return new Project(name, optionalText(Project.class, "description", paragraph(row.description()),
                PROJECT_DESCRIPTION, warnings), url(row.url(), PROJECT_URL, warnings));
    }

    private <T> String entryName(Class<T> type, String property, String raw, Field field, Set<ResumeCandidateWarning> warnings) {
        String value = clean(raw);
        if (value != null && validator.validateValue(type, property, value).isEmpty()) return value;
        warn(warnings, field, ENTRY_OMITTED, value == null ? REQUIRED : LENGTH);
        return null;
    }

    private <T> String optionalText(Class<T> type, String property, String value, Field field, Set<ResumeCandidateWarning> warnings) {
        if (value == null || validator.validateValue(type, property, value).isEmpty()) return value;
        warn(warnings, field, FIELD_OMITTED, LENGTH);
        return null;
    }

    private String url(String raw, Field field, Set<ResumeCandidateWarning> warnings) {
        String value = trim(raw);
        if (value == null || validUrl(value)) return value;
        if (!value.startsWith("//") && !value.contains("://")) {
            String upgraded = "https://" + value;
            if (validUrl(upgraded)) {
                URI uri = URI.create(upgraded);
                if (uri.getPort() == -1 && uri.getHost().length() <= 253 && WEB_HOST.matcher(uri.getHost()).matches()) {
                    warn(warnings, field, HTTPS_ADDED, WEB_URL);
                    return upgraded;
                }
            }
        }
        warn(warnings, field, FIELD_OMITTED, WEB_URL);
        return null;
    }

    private boolean validUrl(String value) {
        return validator.validateValue(Project.class, "url", value).isEmpty();
    }

    private String phone(String raw, Set<ResumeCandidateWarning> warnings) {
        String value = trim(raw);
        if (value == null) return null;
        var extension = PHONE_EXTENSION.matcher(value);
        boolean hasExtension = extension.matches();
        String base = hasExtension ? extension.group(1).strip() : value;
        String normalized = base.replaceAll("(?U)[\\s().-]", "");
        if ((normalized.startsWith("+") && OPTIONAL_TRUNK_ZERO.matcher(base).find())
                || !validator.validateValue(ProfileData.class, "phoneNumber", normalized).isEmpty()) {
            warn(warnings, PHONE_NUMBER, FIELD_OMITTED, PHONE_FORMAT);
            return null;
        }
        if (hasExtension) warn(warnings, PHONE_NUMBER, PHONE_EXTENSION_OMITTED, PHONE_FORMAT);
        return normalized;
    }

    private DateRange dates(String rawStart, String rawEnd, Field startField, Field endField,
            Set<ResumeCandidateWarning> warnings) {
        var start = date(rawStart, startField, warnings);
        var end = date(rawEnd, endField, warnings);
        if (start != null && end != null && end.isBefore(start)) {
            warn(warnings, startField, FIELD_OMITTED, DATE_ORDER);
            warn(warnings, endField, FIELD_OMITTED, DATE_ORDER);
            return new DateRange(null, null);
        }
        return new DateRange(start, end);
    }

    private LocalDate date(String raw, Field field, Set<ResumeCandidateWarning> warnings) {
        String value = trim(raw);
        if (value == null) return null;
        if (ISO_DATE.matcher(value).matches()) {
            try { return LocalDate.parse(value); }
            catch (DateTimeParseException invalid) { /* Use the same warning for invalid and incomplete dates. */ }
        }
        warn(warnings, field, FIELD_OMITTED, DATE_FORMAT);
        return null;
    }

    private static <T> List<T> bounded(List<T> values, int maximum, Field field) {
        if (values == null) return List.of();
        if (values.size() > maximum) {
            throw ResumeGenerationException.invalid(ResumeGenerationException.Stage.NORMALIZATION, field, COLLECTION_LIMIT, "STOP");
        }
        if (values.stream().anyMatch(Objects::isNull)) {
            throw ResumeGenerationException.invalid(ResumeGenerationException.Stage.NORMALIZATION, field, NULL_ENTRY, "STOP");
        }
        return values;
    }

    private static void warn(Set<ResumeCandidateWarning> warnings, Field field, Action action, Constraint constraint) {
        warnings.add(new ResumeCandidateWarning(field, action, constraint));
    }

    private static ResumeCandidateDraft.Link link(String label, String url) {
        return url == null ? null : new ResumeCandidateDraft.Link(label, url);
    }

    private static String dateText(LocalDate date) { return date == null ? null : date.toString(); }

    private static String trim(String value) {
        if (value == null) return null;
        String trimmed = EDGE_WHITESPACE.matcher(value).replaceAll("");
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static String clean(String value) {
        String stripped = trim(value);
        return stripped == null ? null : stripped.replaceAll("(?U)\\s+", " ");
    }

    private static String paragraph(String value) {
        return trim(value == null ? null : value.replace("\r\n", "\n").replace('\r', '\n'));
    }

    private record DateRange(LocalDate start, LocalDate end) {}
}
