package com.nakshatra.resume.parsing.service;

import static com.nakshatra.resume.parsing.ResumeParsingTiming.Stage.*;
import static com.nakshatra.resume.parsing.ResumeParsingTiming.measure;

import com.nakshatra.common.exception.ResourceNotFoundException;
import com.nakshatra.resume.parsing.ResumeParsingTiming;
import com.nakshatra.resume.parsing.config.ResumeParsingSettings;
import com.nakshatra.resume.parsing.dto.ResumeCandidateDraft;
import com.nakshatra.resume.parsing.dto.ResumeParseFailure;
import com.nakshatra.resume.parsing.extraction.ResumeTextExtractionException;
import com.nakshatra.resume.parsing.extraction.ResumeTextExtractor;
import com.nakshatra.resume.parsing.repository.ResumeParseJobRepository;
import com.nakshatra.resume.parsing.repository.ResumeParseJobRepository.Claim;
import com.nakshatra.resume.service.ResumeStorageException;
import com.nakshatra.resume.storage.ResumeStorageEnabled;
import java.util.Objects;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.stereotype.Component;

@Component
@ResumeStorageEnabled
public class ResumeParsingWorker {
    private static final Logger log = LoggerFactory.getLogger(ResumeParsingWorker.class);
    private final ResumeParseJobRepository jobs;
    private final ResumeParsingService parsing;
    private final ResumeParsingSettings settings;
    private final ResumeTextExtractor extractor;
    private final ResumeCandidateGenerator generator;
    private final Duration generationTimeout;
    private final MeterRegistry metrics;

    public ResumeParsingWorker(ResumeParseJobRepository jobs, ResumeParsingService parsing,
            ResumeParsingSettings settings, ResumeTextExtractor extractor, ResumeCandidateGenerator generator,
            @Value("${app.resume.parsing.gemini.timeout:25s}") Duration generationTimeout, MeterRegistry metrics) {
        this.jobs = jobs;
        this.parsing = parsing;
        this.settings = settings;
        this.extractor = extractor;
        this.generator = generator;
        this.generationTimeout = generationTimeout;
        this.metrics = metrics;
    }

    /** Each repository command commits independently. No transaction spans extraction or generation. */
    public void runOnce() {
        long started = System.nanoTime();
        jobs.expireBatch();
        jobs.failExhaustedLeases(settings.maxAttempts());
        long claimStarted = System.nanoTime();
        var claimed = jobs.claim(settings.leaseDuration(), settings.maxAttempts());
        if (claimed.isEmpty()) return;
        var claim = claimed.get();
        try (var job = MDC.putCloseable("resumeParseJob", claim.jobId().toString());
             var attempt = MDC.putCloseable("resumeParseAttempt", Integer.toString(claim.attemptCount()))) {
            ResumeParsingTiming.record(CLAIM_DB, claimStarted);
            log.info("resume_parse_claim jobId={} attempt={} source={} waitMs={} overdueMs={} maintenanceMs={}",
                    claim.jobId(), claim.attemptCount(), claim.recoveredLease() ? "LEASE_RECOVERY"
                            : claim.attemptCount() == 1 ? "INITIAL_QUEUE" : "SCHEDULED_RETRY",
                    claim.waitMs(), claim.overdueMs(), Duration.ofNanos(claimStarted - started).toMillis());
            process(claim);
        }
    }

    private void process(Claim claim) {
        try {
            boolean gemini = settings.provider() == ResumeParsingSettings.Provider.GEMINI;
            if (settings.provider() == ResumeParsingSettings.Provider.DISABLED) {
                throw new ResumeGenerationException(ResumeParseFailure.AI_DISABLED);
            }
            if (gemini && !claim.geminiConsented()) {
                throw new ResumeGenerationException(ResumeParseFailure.CONSENT_REQUIRED);
            }
            var text = extractor.extract(claim.ownerId(), claim.resumeId(), claim.versionId());
            if (gemini) {
                if (!measure(ELIGIBILITY_DB, () -> jobs.eligible(claim))) {
                    log.info("resume_parse_generation_skipped jobId={} attempt={} outcome=SOURCE_INELIGIBLE",
                            claim.jobId(), claim.attemptCount());
                    return;
                }
                if (!measure(ELIGIBILITY_DB, () -> jobs.hasGenerationBudget(claim, generationTimeout))) {
                    throw ResumeGenerationException.unavailable(GeminiFailure.Category.INSUFFICIENT_LEASE_BUDGET);
                }
                if (claim.attemptCount() > 1) metrics.counter("resume.gemini.retry.attempt").increment();
            }
            ResumeCandidateDraft draft = Objects.requireNonNull(generator.generate(text));
            for (var warning : draft.warnings()) {
                log.info("resume_candidate_adjusted jobId={} attempt={} stage=NORMALIZATION field={} constraint={} action={} finishReason=STOP retryable=false",
                        claim.jobId(), claim.attemptCount(), warning.field().path(), warning.constraint(), warning.action());
            }
            boolean published = measure(PUBLISH_TRANSACTION, () -> parsing.publish(claim, draft));
            log.info("resume_parse_publication jobId={} attempt={} published={}", claim.jobId(), claim.attemptCount(), published);
        } catch (ResumeGenerationException failure) {
            var observed = failure.observation();
            var classification = failure.providerFailure();
            Duration hint = observed == null ? null : observed.retryAfter();
            Duration retryDelay = null;
            try {
                retryDelay = recordFailure(claim, failure.code(), failure.retryable(), hint).retryDelay();
            } finally {
                log.info("resume_generation_rejected jobId={} attempt={} stage={} field={} constraint={} finishReason={} retryable={} code={} providerCategory={} status={} dispatched={} requestMs={} timeoutMs={} retryAfterMs={} retryAfterExceedsWindow={} retryDelayMs={} providerRequestId={} inputTokens={} outputTokens={}",
                        claim.jobId(), claim.attemptCount(), failure.stage(), failure.field().path(), failure.constraint(),
                        failure.finishReason(), failure.retryable(), failure.code(),
                        classification == null ? null : classification.category(), classification == null ? null : classification.status(),
                        observed != null && observed.dispatched(), observed == null ? null : observed.elapsedMs(),
                        observed == null ? generationTimeout.toMillis() : observed.timeoutMs(),
                        hint == null || hint.compareTo(GeminiTransport.MAX_RETRY_AFTER) > 0 ? null : hint.toMillis(),
                        hint != null && hint.compareTo(GeminiTransport.MAX_RETRY_AFTER) > 0,
                        retryDelay == null ? null : retryDelay.toMillis(), observed == null ? null : observed.requestId(),
                        observed == null ? null : observed.inputTokens(), observed == null ? null : observed.outputTokens());
            }
        } catch (ResumeTextExtractionException failure) {
            var code = switch (failure.reason()) {
                case UNSUPPORTED_FORMAT -> ResumeParseFailure.UNSUPPORTED_FORMAT;
                case UNREADABLE_DOCUMENT -> ResumeParseFailure.UNREADABLE_DOCUMENT;
                case NO_TEXT -> ResumeParseFailure.NO_TEXT;
                case LIMIT_EXCEEDED -> ResumeParseFailure.LIMIT_EXCEEDED;
                case BUSY -> ResumeParseFailure.EXTRACTION_BUSY;
            };
            recordFailure(claim, code, code == ResumeParseFailure.EXTRACTION_BUSY, null);
        } catch (ResumeStorageException failure) {
            recordFailure(claim, ResumeParseFailure.STORAGE_UNAVAILABLE, true, null);
        } catch (ResourceNotFoundException failure) {
            recordFailure(claim, ResumeParseFailure.SOURCE_UNAVAILABLE, false, null);
        } catch (RuntimeException failure) {
            log.warn("Resume parsing failed unexpectedly. Job ID {}", claim.jobId());
            recordFailure(claim, ResumeParseFailure.INTERNAL_ERROR, false, null);
        }
    }

    private ResumeParsingService.FailureResult recordFailure(Claim claim, ResumeParseFailure code,
            boolean retryable, Duration hint) {
        ResumeParsingService.FailureResult result;
        try {
            result = measure(FAILURE_TRANSACTION, () -> parsing.recordFailure(claim, code, retryable, hint));
        } catch (RuntimeException failure) {
            log.warn("resume_parse_failure_transition jobId={} attempt={} code={} outcome=TRANSACTION_ERROR",
                    claim.jobId(), claim.attemptCount(), code);
            throw failure;
        }
        log.info("resume_parse_failure_transition jobId={} attempt={} code={} outcome={} retryDelayMs={}",
                claim.jobId(), claim.attemptCount(), code, result.outcome(),
                result.retryDelay() == null ? null : result.retryDelay().toMillis());
        return result;
    }
}
