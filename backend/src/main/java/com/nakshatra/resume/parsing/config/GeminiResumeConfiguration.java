package com.nakshatra.resume.parsing.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.genai.Client;
import com.google.genai.types.ClientOptions;
import com.google.genai.types.HttpOptions;
import com.google.genai.types.HttpRetryOptions;
import com.nakshatra.resume.parsing.service.GeminiResumeDraftGenerator;
import com.nakshatra.resume.parsing.service.GeminiTransport;
import com.nakshatra.resume.parsing.service.ResumeCandidateGenerator;
import com.nakshatra.resume.storage.ResumeStorageEnabled;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.observation.ObservationRegistry;
import jakarta.validation.Validator;
import java.time.Duration;
import java.util.List;
import org.springframework.ai.google.genai.GoogleGenAiChatModel;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.retry.support.RetryTemplate;

@Configuration(proxyBeanMethods = false)
@ResumeStorageEnabled
@ConditionalOnProperty(name = "app.resume.parsing.provider", havingValue = "gemini")
@EnableConfigurationProperties(GeminiResumeSettings.class)
public class GeminiResumeConfiguration {

    @Bean(destroyMethod = "close")
    Client resumeGeminiClient(GeminiResumeSettings settings, ResumeParsingSettings parsing, GeminiTransport transport) {
        return createClient(System.getenv("GEMINI_API_KEY"), settings, parsing, transport, "https://generativelanguage.googleapis.com");
    }

    @Bean
    GeminiTransport resumeGeminiTransport(MeterRegistry metrics,
            @Value("${NAKSHATRA_GEMINI_BENCHMARK_DISPATCH_BUDGET:0}") int benchmarkDispatchBudget) {
        return new GeminiTransport(metrics, benchmarkDispatchBudget);
    }

    static Client createClient(String apiKey, GeminiResumeSettings settings, ResumeParsingSettings parsing,
            GeminiTransport transport, String endpoint) {
        if (apiKey == null || apiKey.isBlank()) throw new IllegalStateException("GEMINI_API_KEY is required");
        if (parsing.leaseDuration().compareTo(settings.timeout().plus(Duration.ofSeconds(30))) < 0) {
            throw new IllegalStateException("Resume parsing lease must allow Gemini timeout plus 30 seconds");
        }
        try {
            return Client.builder().apiKey(apiKey.strip()).vertexAI(false)
                    .clientOptions(ClientOptions.builder().customHttpClient(transport.client(settings.timeout())).build())
                    .httpOptions(HttpOptions.builder().baseUrl(endpoint)
                            .apiVersion("v1beta")
                            .retryOptions(HttpRetryOptions.builder().attempts(1)
                                    .httpStatusCodes(List.of()).build()).build()).build();
        } catch (RuntimeException failure) {
            throw new IllegalStateException("Gemini client initialization failed");
        }
    }

    @Bean
    ResumeCandidateGenerator geminiResumeCandidateGenerator(Client resumeGeminiClient, GeminiResumeSettings settings,
            ObjectMapper mapper, Validator validator, MeterRegistry metrics, GeminiTransport transport) {
        var model = GoogleGenAiChatModel.builder().genAiClient(resumeGeminiClient)
                .retryTemplate(RetryTemplate.builder().maxAttempts(1).build())
                .observationRegistry(ObservationRegistry.NOOP).build();
        return new GeminiResumeDraftGenerator(model, settings, mapper, validator, metrics, transport);
    }
}
