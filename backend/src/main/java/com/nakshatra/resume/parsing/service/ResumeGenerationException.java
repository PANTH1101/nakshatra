package com.nakshatra.resume.parsing.service;

import com.nakshatra.resume.parsing.dto.ResumeParseFailure;
import com.nakshatra.resume.parsing.dto.ResumeCandidateWarning.Constraint;
import com.nakshatra.resume.parsing.dto.ResumeCandidateWarning.Field;

import java.util.Set;

/** A provider failure suitable for crossing the worker boundary without retaining the cause. */
public final class ResumeGenerationException extends RuntimeException {
    public enum Stage { PREPARATION, PROVIDER, ENVELOPE, DECODING, NORMALIZATION, VALIDATION }

    private static final Set<String> KNOWN_FINISH_REASONS = Set.of(
            "STOP", "MAX_TOKENS", "SAFETY", "PROHIBITED_CONTENT", "RECITATION", "BLOCKLIST", "SPII",
            "MALFORMED_FUNCTION_CALL", "UNEXPECTED_TOOL_CALL", "OTHER");
    private final ResumeParseFailure code;
    private final Stage stage;
    private final Field field;
    private final Constraint constraint;
    private final String finishReason;
    private final GeminiFailure providerFailure;
    private final GeminiTransport.Observation observation;

    public ResumeGenerationException(ResumeParseFailure code) {
        this(code, Stage.PREPARATION, Field.DRAFT, null, null);
    }

    ResumeGenerationException(ResumeParseFailure code, Stage stage, Field field, Constraint constraint, String finishReason) {
        this(code, stage, field, constraint, finishReason, null, null);
    }

    private ResumeGenerationException(ResumeParseFailure code, Stage stage, Field field, Constraint constraint,
            String finishReason, GeminiFailure providerFailure, GeminiTransport.Observation observation) {
        super(code.name());
        this.code = code;
        this.stage = stage;
        this.field = field;
        this.constraint = constraint;
        this.finishReason = finishReason == null ? null : KNOWN_FINISH_REASONS.contains(finishReason) ? finishReason : "OTHER";
        this.providerFailure = providerFailure;
        this.observation = observation;
    }

    static ResumeGenerationException provider(GeminiFailure failure, GeminiTransport.Observation observation) {
        var constraint = failure.code() == ResumeParseFailure.INVALID_PROVIDER_OUTPUT
                ? Constraint.RESPONSE_SHAPE : Constraint.TRANSPORT;
        return new ResumeGenerationException(failure.code(), Stage.PROVIDER, Field.DRAFT, constraint,
                null, failure, observation);
    }

    static ResumeGenerationException unavailable(GeminiFailure.Category category) {
        var failure = new GeminiFailure(ResumeParseFailure.PROVIDER_UNAVAILABLE, category, null);
        return new ResumeGenerationException(failure.code(), Stage.PREPARATION, Field.DRAFT, null, null, failure, null);
    }

    ResumeGenerationException observed(GeminiTransport.Observation details) {
        if (observation != null) return this;
        var failure = new GeminiFailure(code, GeminiFailure.Category.INVALID_RESPONSE, details.status());
        return new ResumeGenerationException(code, stage, field, constraint, finishReason, failure, details);
    }

    static ResumeGenerationException invalid(Stage stage, Field field, Constraint constraint, String finishReason) {
        return new ResumeGenerationException(ResumeParseFailure.INVALID_PROVIDER_OUTPUT, stage, field, constraint, finishReason);
    }

    public ResumeParseFailure code() {
        return code;
    }

    public boolean retryable() {
        return code == ResumeParseFailure.PROVIDER_UNAVAILABLE;
    }

    public Stage stage() { return stage; }
    public Field field() { return field; }
    public Constraint constraint() { return constraint; }
    public String finishReason() { return finishReason; }
    GeminiFailure providerFailure() { return providerFailure; }
    GeminiTransport.Observation observation() { return observation; }
}
