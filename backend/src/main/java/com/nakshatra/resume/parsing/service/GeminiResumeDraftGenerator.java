package com.nakshatra.resume.parsing.service;

import static com.nakshatra.resume.parsing.ResumeParsingTiming.Stage.*;
import static com.nakshatra.resume.parsing.ResumeParsingTiming.measure;
import static com.nakshatra.resume.parsing.dto.ResumeParseFailure.*;
import static com.nakshatra.resume.parsing.dto.ResumeCandidateWarning.Constraint.*;
import static com.nakshatra.resume.parsing.service.ResumeGenerationException.Stage.*;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonMappingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import com.fasterxml.jackson.databind.cfg.CoercionAction;
import com.fasterxml.jackson.databind.cfg.CoercionInputShape;
import com.fasterxml.jackson.databind.type.LogicalType;
import com.nakshatra.resume.parsing.config.GeminiResumeSettings;
import com.nakshatra.resume.parsing.dto.ResumeCandidateDraft;
import com.nakshatra.resume.parsing.dto.ResumeCandidateWarning.Field;
import com.nakshatra.resume.parsing.extraction.ResumeTextExtractionResult;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import jakarta.validation.Validator;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.Semaphore;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.google.genai.GoogleGenAiChatOptions;
import org.springframework.core.io.ClassPathResource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;

public final class GeminiResumeDraftGenerator implements ResumeCandidateGenerator {
    private static final Logger log = LoggerFactory.getLogger(GeminiResumeDraftGenerator.class);
    private final ChatModel model;
    private final GeminiResumeSettings settings;
    private final ObjectReader reader;
    private final ResumeCandidateNormalizer normalizer;
    private final MeterRegistry metrics;
    private final Semaphore slots;
    private final GeminiTransport transport;
    private final String systemPrompt = resource("gemini-system-prompt.txt");
    private final String schema = resource("gemini-schema.json");

    public GeminiResumeDraftGenerator(ChatModel model, GeminiResumeSettings settings, ObjectMapper mapper,
            Validator validator, MeterRegistry metrics) {
        this(model, settings, mapper, validator, metrics, new GeminiTransport(metrics));
    }

    public GeminiResumeDraftGenerator(ChatModel model, GeminiResumeSettings settings, ObjectMapper mapper,
            Validator validator, MeterRegistry metrics, GeminiTransport transport) {
        this.model = model;
        this.settings = settings;
        var strict = mapper.copy().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .enable(DeserializationFeature.FAIL_ON_IGNORED_PROPERTIES)
                .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .disable(DeserializationFeature.ACCEPT_SINGLE_VALUE_AS_ARRAY, DeserializationFeature.UNWRAP_SINGLE_VALUE_ARRAYS);
        strict.coercionConfigFor(LogicalType.Textual)
                .setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
                .setCoercion(CoercionInputShape.Float, CoercionAction.Fail)
                .setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail);
        this.reader = strict.readerFor(ProviderResumeDraft.class);
        this.normalizer = new ResumeCandidateNormalizer(validator);
        this.metrics = metrics;
        this.transport = transport;
        this.slots = new Semaphore(settings.maxConcurrentRequests());
    }

    @Override
    public ResumeCandidateDraft generate(ResumeTextExtractionResult extraction) {
        String text = extraction.text();
        if (text.isBlank()) throw new ResumeGenerationException(NO_TEXT);
        if (text.codePointCount(0, text.length()) > settings.maxInputCharacters()) {
            throw new ResumeGenerationException(LIMIT_EXCEEDED);
        }
        if (!measure(LOCAL_CAPACITY_ACQUISITION, slots::tryAcquire)) throw ResumeGenerationException.unavailable(GeminiFailure.Category.LOCAL_CAPACITY);
        var timer = Timer.start(metrics);
        String outcome = "success";
        try (var attempt = transport.begin(settings.timeout())) {
            var options = GoogleGenAiChatOptions.builder().model(settings.model()).temperature(settings.temperature())
                    .candidateCount(1).maxOutputTokens(settings.maxOutputTokens())
                    .responseMimeType("application/json").responseSchema(schema)
                    .internalToolExecutionEnabled(false).build();
            ChatResponse response;
            try {
                response = measure(PROVIDER_CALL,
                        () -> model.call(new Prompt(List.of(new SystemMessage(systemPrompt), new UserMessage(text)), options)));
            } catch (RuntimeException failure) {
                attempt.stop(null, null);
                var observed = attempt.snapshot();
                throw ResumeGenerationException.provider(GeminiFailure.classify(failure, observed), observed);
            }
            var usage = response == null ? null : response.getMetadata().getUsage();
            attempt.stop(usage == null ? null : usage.getPromptTokens(), usage == null ? null : usage.getCompletionTokens());
            var observed = attempt.snapshot();
            try {
                var draft = measure(CANDIDATE_PROCESSING, () -> decode(response));
                if (MDC.get("resumeParseJob") != null) {
                    log.info("resume_generation_succeeded jobId={} attempt={} stage=PROVIDER status={} dispatched={} requestMs={} timeoutMs={} providerRequestId={} inputTokens={} outputTokens={}",
                            MDC.get("resumeParseJob"), MDC.get("resumeParseAttempt"), observed.status(), observed.dispatched(),
                            observed.elapsedMs(), observed.timeoutMs(), observed.requestId(), observed.inputTokens(), observed.outputTokens());
                }
                return draft;
            } catch (ResumeGenerationException failure) {
                throw failure.observed(observed);
            }
        } catch (ResumeGenerationException failure) {
            outcome = failure.code().name();
            throw failure;
        } finally {
            timer.stop(metrics.timer("resume.gemini.generation", "outcome", outcome));
            slots.release();
        }
    }

    private ResumeCandidateDraft decode(ChatResponse response) {
        if (response == null) throw ResumeGenerationException.invalid(ENVELOPE, Field.DRAFT, RESPONSE_SHAPE, null);
        var usage = response.getMetadata().getUsage();
        if (usage != null) {
            tokens("input", usage.getPromptTokens());
            tokens("output", usage.getCompletionTokens());
        }
        var generation = response.getResult();
        if (generation == null) throw new ResumeGenerationException(GENERATION_BLOCKED, ENVELOPE, Field.DRAFT, FINISH_REASON, null);
        String reason = generation.getMetadata().getFinishReason();
        if ("SAFETY".equals(reason) || "PROHIBITED_CONTENT".equals(reason) || "RECITATION".equals(reason)
                || "BLOCKLIST".equals(reason) || "SPII".equals(reason)) {
            throw new ResumeGenerationException(GENERATION_BLOCKED, ENVELOPE, Field.DRAFT, FINISH_REASON, reason);
        }
        if (!"STOP".equals(reason)) throw ResumeGenerationException.invalid(ENVELOPE, Field.DRAFT, FINISH_REASON, reason);
        String json = generation.getOutput().getText();
        if (json == null || json.isBlank()) {
            throw ResumeGenerationException.invalid(ENVELOPE, Field.DRAFT, EMPTY_DRAFT, reason);
        }
        if (json.length() > settings.maxOutputBytes()
                || json.getBytes(StandardCharsets.UTF_8).length > settings.maxOutputBytes()) {
            throw ResumeGenerationException.invalid(ENVELOPE, Field.DRAFT, RESPONSE_SIZE, reason);
        }
        ProviderResumeDraft draft;
        try {
            draft = reader.readValue(json);
        } catch (JsonMappingException failure) {
            var path = new StringBuilder();
            for (var part : failure.getPath()) {
                if (part.getFieldName() == null) path.append("[]");
                else {
                    if (!path.isEmpty()) path.append('.');
                    path.append(part.getFieldName());
                }
            }
            throw ResumeGenerationException.invalid(DECODING, Field.fromPath(path.toString()), RESPONSE_SHAPE, reason);
        } catch (IOException | IllegalArgumentException failure) {
            throw ResumeGenerationException.invalid(DECODING, Field.DRAFT, RESPONSE_SHAPE, reason);
        }
        if (draft == null) throw ResumeGenerationException.invalid(DECODING, Field.DRAFT, EMPTY_DRAFT, reason);
        return normalizer.normalize(draft);
    }

    private void tokens(String kind, Integer count) {
        if (count != null && count > 0) metrics.counter("resume.gemini.tokens", "kind", kind).increment(count);
    }

    private static String resource(String name) {
        try (var input = new ClassPathResource("resume-parsing/" + name).getInputStream()) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException failure) {
            throw new IllegalStateException("Resume Gemini schema or prompt is unavailable");
        }
    }

}
