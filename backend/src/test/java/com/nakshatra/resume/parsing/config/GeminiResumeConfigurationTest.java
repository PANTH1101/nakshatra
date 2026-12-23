package com.nakshatra.resume.parsing.config;

import static org.assertj.core.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.genai.Client;
import com.nakshatra.resume.parsing.dto.ResumeParseFailure;
import com.nakshatra.resume.parsing.extraction.ResumeTextExtractionResult;
import com.nakshatra.resume.parsing.service.ResumeCandidateGenerator;
import com.nakshatra.resume.parsing.service.GeminiTransport;
import com.nakshatra.resume.parsing.service.ResumeGenerationException;
import com.sun.net.httpserver.HttpServer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.validation.Validation;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class GeminiResumeConfigurationTest {
    private final GeminiResumeSettings settings = new GeminiResumeSettings("gemini-3.1-flash-lite",
            Duration.ofSeconds(1), 1000, 4096, 512, 1, 0.1);
    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();

    private final SimpleMeterRegistry metrics = new SimpleMeterRegistry();
    private final GeminiTransport transport = new GeminiTransport(metrics);

    @Test
    void validatesConfigurationWithoutReadingAnyRealKey() {
        assertThatThrownBy(() -> GeminiResumeConfiguration.createClient(" ", settings, parsing(Duration.ofMinutes(2)), transport, "http://127.0.0.1"))
                .hasMessage("GEMINI_API_KEY is required");
        assertThatThrownBy(() -> GeminiResumeConfiguration.createClient("synthetic-test", settings, parsing(Duration.ofSeconds(20)), transport, "http://127.0.0.1"))
                .hasMessageContaining("lease");
        assertThatThrownBy(() -> new GeminiResumeSettings("https://invalid", Duration.ofSeconds(2),
                1000, 4096, 512, 1, 0.1)).hasMessage("Invalid GEMINI_MODEL");
    }

    @Test
    void disabledProviderStartsWithoutCredentialsOrAClient() {
        new ApplicationContextRunner()
                .withPropertyValues("spring.profiles.active=test", "app.resume.parsing.worker-enabled=false")
                .withUserConfiguration(ResumeParsingConfiguration.class, GeminiResumeConfiguration.class)
                .run(context -> {
                    assertThat(context).hasSingleBean(ResumeCandidateGenerator.class).doesNotHaveBean(Client.class);
                    var generator = context.getBean(ResumeCandidateGenerator.class);
                    assertThatExceptionOfType(ResumeGenerationException.class)
                            .isThrownBy(() -> generator.generate(extraction()))
                            .satisfies(error -> assertThat(error.code()).isEqualTo(ResumeParseFailure.AI_DISABLED));
                });
    }

    @Test
    void usesNativeSchemaOnTheWireAndMakesOneRequestPerAttempt() throws Exception {
        var request = new AtomicReference<JsonNode>();
        var status = new AtomicInteger(200);
        var calls = new AtomicInteger();
        var stalled = new CountDownLatch(1);
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            try (exchange) {
                calls.incrementAndGet();
                request.set(mapper.readTree(exchange.getRequestBody()));
                int code = status.get();
                if (code == 503) exchange.getResponseHeaders().set("Retry-After", "0");
                if (code == 307) exchange.getResponseHeaders().set("Location", "/redirect");
                if (code == 408) {
                    try { stalled.await(3, TimeUnit.SECONDS); } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                    }
                    return;
                }
                String json = code == 200 ? """
                        {"modelVersion":"gemini-3.1-flash-lite",
                         "candidates":[{"content":{"parts":[{"text":"{\\"fullName\\":\\"Sample Applicant\\"}"}],"role":"model"},"finishReason":"STOP"}],
                         "usageMetadata":{"promptTokenCount":12,"candidatesTokenCount":8,"totalTokenCount":20}}
                        """ : "{\"error\":{\"code\":" + code + ",\"message\":\"private fixture\"}}";
                byte[] payload = json.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(code, payload.length);
                exchange.getResponseBody().write(payload);
            }
        });
        server.start();
        String endpoint = "http://127.0.0.1:" + server.getAddress().getPort();
        try (var client = GeminiResumeConfiguration.createClient("synthetic-test", settings,
                    parsing(Duration.ofMinutes(2)), transport, endpoint);
                var factory = Validation.buildDefaultValidatorFactory()) {
            var generator = new GeminiResumeConfiguration().geminiResumeCandidateGenerator(client, settings, mapper,
                    factory.getValidator(), metrics, transport);
            assertThat(generator.generate(extraction()).fullName()).isEqualTo("Sample Applicant");
            assertThat(request.get().at("/generationConfig/responseMimeType").asText()).isEqualTo("application/json");
            assertThat(request.get().at("/generationConfig/responseJsonSchema/type").asText()).isEqualTo("object");
            assertThat(request.get().at("/generationConfig/responseJsonSchema/properties/fullName/anyOf/1/type").asText())
                    .isEqualTo("null");
            assertThat(request.get().path("tools").isMissingNode()).isTrue();
            assertThat(request.get().at("/contents/0/parts/0/text").asText()).isEqualTo("Synthetic resume");
            assertThat(metrics.counter("resume.gemini.tokens", "kind", "input").count()).isEqualTo(12);

            for (int code : List.of(429, 503, 500, 403, 307, 408)) {
                int before = calls.get();
                status.set(code);
                assertThatExceptionOfType(ResumeGenerationException.class).isThrownBy(() -> generator.generate(extraction()))
                        .satisfies(error -> {
                            assertThat(error.retryable()).isEqualTo(code != 403 && code != 307);
                            assertThat(error.getCause()).isNull();
                        });
                assertThat(calls.get()).isEqualTo(before + 1);
                assertThat(metrics.counter("resume.gemini.outbound").count()).isEqualTo(calls.get());
            }
        } finally {
            stalled.countDown();
            server.stop(0);
        }
    }

    private static ResumeTextExtractionResult extraction() {
        return new ResumeTextExtractionResult("Synthetic resume", 1, 16);
    }

    @Test
    void transportStopsTheSixtyFirstGenerationBeforeSendingIt() throws Exception {
        try (var factory = Validation.buildDefaultValidatorFactory();
             var loopback = new GeminiLoopback(mapper, factory.getValidator(), List.of(200), null, 60)) {
            for (int request = 0; request < 60; request++) {
                assertThat(loopback.generator().generate(extraction()).fullName()).isEqualTo("Synthetic Applicant");
            }
            assertThatExceptionOfType(ResumeGenerationException.class)
                    .isThrownBy(() -> loopback.generator().generate(extraction()))
                    .satisfies(failure -> assertThat(failure.retryable()).isFalse());
            assertThat(loopback.requests()).isEqualTo(60);
            assertThat(loopback.dispatched()).isEqualTo(60);
        }
    }

    private static ResumeParsingSettings parsing(Duration lease) {
        return new ResumeParsingSettings(Duration.ofHours(24), lease, Duration.ofSeconds(5), 3,
                ResumeParsingSettings.Provider.GEMINI);
    }
}
