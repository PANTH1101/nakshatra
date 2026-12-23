package com.nakshatra.resume.parsing.service;

import com.nakshatra.applicant.dto.ProfileData;
import com.nakshatra.applicant.service.ApplicantProfileService;
import com.nakshatra.common.exception.ConflictException;
import com.nakshatra.common.exception.InvalidRequestException;
import com.nakshatra.common.exception.ResourceNotFoundException;
import com.nakshatra.resume.parsing.config.ResumeParsingSettings;
import com.nakshatra.resume.parsing.dto.ResumeCandidateDraft;
import com.nakshatra.resume.parsing.dto.ConfirmResumeParseRequest;
import com.nakshatra.resume.parsing.dto.ResumeParseFailure;
import com.nakshatra.resume.parsing.dto.ResumeParseJob;
import com.nakshatra.resume.parsing.dto.ResumeParseStatus;
import com.nakshatra.resume.parsing.repository.ResumeParseJobRepository;
import com.nakshatra.resume.parsing.repository.ResumeParseJobRepository.Claim;
import com.nakshatra.resume.repository.ResumeRepository;
import com.nakshatra.resume.storage.ResumeStorageEnabled;
import java.time.Duration;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@ResumeStorageEnabled
public class ResumeParsingService {
    public static final String GEMINI_DISCLOSURE_VERSION = "gemini-resume-v1";
    public static final String GEMINI_DISCLOSURE = "Nakshatra sends extracted resume text, which may include personal "
            + "information, to Google Gemini to generate a draft for your review. Google processes the text under "
            + "its applicable Gemini API terms and may retain it. Your profile changes only after confirmation.";
    private final ResumeRepository resumes;
    private final ResumeParseJobRepository jobs;
    private final ResumeParsingSettings settings;
    private final ApplicantProfileService profiles;

    public ResumeParsingService(ResumeRepository resumes, ResumeParseJobRepository jobs, ResumeParsingSettings settings,
            ApplicantProfileService profiles) {
        this.resumes = resumes;
        this.jobs = jobs;
        this.settings = settings;
        this.profiles = profiles;
    }

    @Transactional
    public ResumeParseJob start(UUID owner, UUID resume, UUID version, String consentVersion) {
        requireVersion(owner, resume, version);
        if (settings.provider() == ResumeParsingSettings.Provider.DISABLED) {
            throw new ConflictException("Resume parsing is disabled");
        }
        boolean gemini = settings.provider() == ResumeParsingSettings.Provider.GEMINI;
        if (gemini && !GEMINI_DISCLOSURE_VERSION.equals(consentVersion)) {
            throw new InvalidRequestException("Consent to the Google Gemini resume disclosure is required");
        }
        jobs.expireVersion(version);
        return jobs.start(version, settings.draftTtl(), gemini);
    }

    @Transactional
    public ResumeParseJob get(UUID owner, UUID resume, UUID version, UUID id) {
        requireVersion(owner, resume, version);
        jobs.expireVersion(version);
        return find(version, id);
    }

    @Transactional
    public boolean discard(UUID owner, UUID resume, UUID version, UUID id) {
        requireVersion(owner, resume, version);
        jobs.expireVersion(version);
        var job = find(version, id);
        return job.status() == ResumeParseStatus.DISCARDED || jobs.discard(version, id);
    }

    @Transactional
    public boolean publish(Claim claim, ResumeCandidateDraft draft) {
        return lockEligibleSource(claim) && jobs.publish(claim, draft, profiles.revisionForReview(claim.ownerId()));
    }

    @Transactional
    public ProfileData confirm(UUID owner, UUID resume, UUID version, UUID id, ConfirmResumeParseRequest request) {
        requireVersion(owner, resume, version);
        var job = jobs.findReviewableForUpdate(version, id).orElseThrow(() -> {
            find(version, id); // Preserve 404 for an unknown job or a job on a different version.
            return new ConflictException("Resume parsing job is no longer ready for review");
        });
        if (!request.expectedProfileRevision().equals(job.profileRevision())) {
            throw new ConflictException("Expected revision does not match the resume parsing draft");
        }
        var updated = profiles.applyReview(owner, job.profileRevision(), request.changes());
        if (!jobs.confirm(version, id, job.profileRevision())) {
            throw new ConflictException("Resume parsing job is no longer ready for review");
        }
        return updated;
    }

    enum FailureOutcome { RETRY_SCHEDULED, FAILED, SOURCE_INELIGIBLE, FENCE_REJECTED }

    record FailureResult(FailureOutcome outcome, Duration retryDelay) {}

    @Transactional
    public FailureResult recordFailure(Claim claim, ResumeParseFailure failure, boolean retryable, Duration retryAfter) {
        if (!lockEligibleSource(claim)) return new FailureResult(FailureOutcome.SOURCE_INELIGIBLE, null);
        if (retryable && claim.attemptCount() < settings.maxAttempts()
                && (retryAfter == null || retryAfter.compareTo(GeminiTransport.MAX_RETRY_AFTER) <= 0)) {
            Duration delay = settings.retryDelay().multipliedBy(1L << (claim.attemptCount() - 1));
            if (retryAfter != null && retryAfter.compareTo(delay) > 0) delay = retryAfter;
            if (jobs.retry(claim, delay)) return new FailureResult(FailureOutcome.RETRY_SCHEDULED, delay);
        }
        return new FailureResult(jobs.fail(claim, failure) ? FailureOutcome.FAILED : FailureOutcome.FENCE_REJECTED, null);
    }

    private boolean lockEligibleSource(Claim claim) {
        // Match ResumeService's lock order. A committed deletion marker blocks late results.
        return resumes.lockApplicant(claim.ownerId()) && jobs.eligible(claim);
    }

    private ResumeParseJob find(UUID version, UUID id) {
        return jobs.find(version, id).orElseThrow(() -> new ResourceNotFoundException("Resume parsing job not found"));
    }

    private void requireVersion(UUID owner, UUID resumeId, UUID version) {
        if (!resumes.lockApplicant(owner)) throw new ResourceNotFoundException("Resume version not found");
        var resume = resumes.find(owner, resumeId).filter(value -> !value.deletionPending());
        if (resume.isEmpty() || resumes.version(resumeId, version).isEmpty()) {
            throw new ResourceNotFoundException("Resume version not found");
        }
    }
}
