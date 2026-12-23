package com.nakshatra.resume.parsing.service;

import static com.nakshatra.resume.parsing.dto.ResumeCandidateWarning.Action.*;
import static com.nakshatra.resume.parsing.dto.ResumeCandidateWarning.Constraint.*;
import static com.nakshatra.resume.parsing.dto.ResumeCandidateWarning.Field.*;
import static org.assertj.core.api.Assertions.*;

import com.nakshatra.resume.parsing.dto.ResumeCandidateDraft;
import com.nakshatra.resume.parsing.dto.ResumeCandidateWarning;
import com.nakshatra.resume.parsing.dto.ResumeParseFailure;
import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class ResumeCandidateNormalizerTest {
    private static final ValidatorFactory FACTORY = Validation.buildDefaultValidatorFactory();
    private final ResumeCandidateNormalizer normalizer = new ResumeCandidateNormalizer(FACTORY.getValidator());

    @AfterAll
    static void closeValidator() {
        FACTORY.close();
    }

    @Test
    void repairsThreeProjectLinksAndPreservesHarmlessCompleteUrls() {
        var draft = normalizer.normalize(candidate(null, " \twww.example.org/me ", List.of("Java"), List.of(
                new ProviderResumeDraft.Project("One", "First", "github.com/example/one"),
                new ProviderResumeDraft.Project("Two", "Second", "github.com/example/two"),
                new ProviderResumeDraft.Project("Three", "Third", " github.com/example/three "),
                new ProviderResumeDraft.Project("Four", "Fourth", " http://example.org/project "))));
        assertThat(draft.projects()).extracting(ResumeCandidateDraft.Project::url).containsExactly(
                "https://github.com/example/one", "https://github.com/example/two", "https://github.com/example/three",
                "http://example.org/project");
        assertThat(draft.professionalLinks()).containsExactly(new ResumeCandidateDraft.Link("Portfolio", "https://www.example.org/me"));
        assertThat(draft.warnings()).containsExactlyInAnyOrder(
                new ResumeCandidateWarning(PROJECT_URL, HTTPS_ADDED, WEB_URL),
                new ResumeCandidateWarning(PORTFOLIO_URL, HTTPS_ADDED, WEB_URL));
    }

    @ParameterizedTest
    @ValueSource(strings = {"javascript:alert(1)", "data:text/html,hello", "file:///tmp/example",
        "ftp://example.org", "https://example.org@other.test/path", "person@example.org",
        "//example.org", "username", "https://", "http://example.org/path with spaces", "example.org:99999/path"})
    void omitsUnsafeOrAmbiguousLinksWithoutDiscardingProjects(String invalid) {
        var draft = normalizer.normalize(candidate(null, invalid, List.of(), List.of(
                new ProviderResumeDraft.Project("One", "Preserve this description", invalid),
                new ProviderResumeDraft.Project("Two", null, invalid),
                new ProviderResumeDraft.Project("Three", "Preserve this too", invalid))));
        assertThat(draft.projects()).containsExactly(
                new ResumeCandidateDraft.Project("One", "Preserve this description", null),
                new ResumeCandidateDraft.Project("Two", null, null),
                new ResumeCandidateDraft.Project("Three", "Preserve this too", null));
        assertThat(draft.professionalLinks()).isEmpty();
        assertThat(draft.warnings()).containsExactlyInAnyOrder(
                new ResumeCandidateWarning(PROJECT_URL, FIELD_OMITTED, WEB_URL),
                new ResumeCandidateWarning(PORTFOLIO_URL, FIELD_OMITTED, WEB_URL));
    }

    @Test
    void keepsValidInternationalPhoneAndDropsOnlyExplicitExtension() {
        var withExtension = normalizer.normalize(candidate("+1 (202) 555-0147 ext. 203", null, List.of(), List.of()));
        assertThat(withExtension.phone()).isEqualTo("+12025550147");
        assertThat(withExtension.warnings()).containsExactly(
                new ResumeCandidateWarning(PHONE_NUMBER, PHONE_EXTENSION_OMITTED, PHONE_FORMAT));

        var withSpaces = normalizer.normalize(candidate("+91 12345-67890", null, List.of(), List.of()));
        assertThat(withSpaces.phone()).isEqualTo("+911234567890");
        assertThat(withSpaces.warnings()).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({
        "'+41 (44) 555-01-16', +41445550116",
        "'+44 20 7946 0117 ext. 47', +442079460117",
        "'+1 (202) 555-0120 x114', +12025550120",
        "'020 7946 0117', 02079460117",
        "'202 555-0120 x114', 2025550120"
    })
    void preservesSourcePhonePrefixAndOnlyTheBaseNumber(String source, String expected) {
        var draft = normalizer.normalize(candidate(source, null, List.of(), List.of()));
        assertThat(draft.phone()).isEqualTo(expected);
    }

    @ParameterizedTest
    @CsvSource({
        "'http://www.example.org/Portfolio/Work', http://www.example.org/Portfolio/Work",
        "'https://www.example.org/Portfolio/Work', https://www.example.org/Portfolio/Work",
        "'www.example.org/Portfolio/Work', https://www.example.org/Portfolio/Work"
    })
    void addsOnlyMissingWebSchemeWhilePreservingHostAndPath(String source, String expected) {
        var draft = normalizer.normalize(candidate(null, source, List.of(), List.of()));
        assertThat(draft.professionalLinks()).containsExactly(new ResumeCandidateDraft.Link("Portfolio", expected));
    }

    @ParameterizedTest
    @ValueSource(strings = {"123 ext. 203", "Call my office", "+44 (0) 12345678", "1234567890123456"})
    void omitsUnrepresentablePhoneWithoutDiscardingOtherFields(String phone) {
        var draft = normalizer.normalize(candidate(phone, null, List.of("Java"), List.of()));
        assertThat(draft.phone()).isNull();
        assertThat(draft.skills()).containsExactly("Java");
        assertThat(draft.warnings()).containsExactly(new ResumeCandidateWarning(PHONE_NUMBER, FIELD_OMITTED, PHONE_FORMAT));
    }

    @Test
    void preservesDescriptionsAndValidEntriesWithoutGuessingOrTruncating() {
        var draft = normalizer.normalize(new ProviderResumeDraft("  Sample Name  ", " ", null, " First\r\n  Second ",
                null, null, null, List.of(" Java ", "java", "  ", "x".repeat(81), "SQL"),
                List.of(new ProviderResumeDraft.Education(" ", null, null, null, null),
                        new ProviderResumeDraft.Education("College", " ".repeat(20), null, "2020", "2024-02-30")),
                List.of(new ProviderResumeDraft.Experience("Studio", null, "2024-08-01", "2023-08-01", " Work\n  text ")),
                List.of(new ProviderResumeDraft.Project("x".repeat(201), "Unusable project", null),
                        new ProviderResumeDraft.Project("Project", "x".repeat(2001), null))));
        assertThat(draft.fullName()).isEqualTo("Sample Name");
        assertThat(draft.summary()).isEqualTo("First\n  Second");
        assertThat(draft.phone()).isNull();
        assertThat(draft.skills()).containsExactly("Java", "SQL");
        assertThat(draft.education()).containsExactly(new ResumeCandidateDraft.Education("College", null, null, null, null));
        assertThat(draft.workExperience()).containsExactly(new ResumeCandidateDraft.Experience("Studio", null, null, null, "Work\n  text"));
        assertThat(draft.projects()).containsExactly(new ResumeCandidateDraft.Project("Project", null, null));
        assertThat(draft.warnings()).contains(
                new ResumeCandidateWarning(INSTITUTION, ENTRY_OMITTED, REQUIRED),
                new ResumeCandidateWarning(PROJECT_NAME, ENTRY_OMITTED, LENGTH),
                new ResumeCandidateWarning(PROJECT_DESCRIPTION, FIELD_OMITTED, LENGTH),
                new ResumeCandidateWarning(EDUCATION_START_DATE, FIELD_OMITTED, DATE_FORMAT),
                new ResumeCandidateWarning(EDUCATION_END_DATE, FIELD_OMITTED, DATE_FORMAT),
                new ResumeCandidateWarning(WORK_START_DATE, FIELD_OMITTED, DATE_ORDER));
    }

    @Test
    void failsIfNoUsableInformationRemains() {
        assertThatExceptionOfType(ResumeGenerationException.class)
                .isThrownBy(() -> normalizer.normalize(candidate("not a phone", "just-a-name", List.of(),
                        List.of(new ProviderResumeDraft.Project("", null, null)))))
                .satisfies(failure -> {
                    assertThat(failure.code()).isEqualTo(ResumeParseFailure.INVALID_PROVIDER_OUTPUT);
                    assertThat(failure.retryable()).isFalse();
                    assertThat(failure.getMessage()).doesNotContain("not a phone", "just-a-name");
                });
    }

    private ProviderResumeDraft candidate(String phone, String portfolio, List<String> skills, List<ProviderResumeDraft.Project> projects) {
        return new ProviderResumeDraft(null, phone, null, null, null, null, portfolio,
                skills, List.of(), List.of(), projects);
    }
}
