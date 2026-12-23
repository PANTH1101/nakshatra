package com.nakshatra.resume.parsing.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.genai.Client;
import com.nakshatra.resume.parsing.service.GeminiTransport;
import com.nakshatra.resume.parsing.service.ResumeCandidateGenerator;
import com.sun.net.httpserver.HttpServer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.validation.Validator;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/** Uses the production configuration against a local Gemini-shaped endpoint. */
public final class GeminiLoopback implements AutoCloseable {
    private final HttpServer server;
    private final java.util.concurrent.ExecutorService executor = Executors.newCachedThreadPool();
    private final SimpleMeterRegistry metrics = new SimpleMeterRegistry();
    private final AtomicInteger requests = new AtomicInteger();
    private final Client client;
    private final ResumeCandidateGenerator generator;

    public GeminiLoopback(ObjectMapper mapper, Validator validator, List<Integer> statuses, String retryAfter) throws IOException {
        this(mapper, validator, statuses, retryAfter, 0);
    }

    GeminiLoopback(ObjectMapper mapper, Validator validator, List<Integer> statuses, String retryAfter,
            int dispatchBudget) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(executor);
        server.createContext("/", exchange -> {
            try (exchange) {
                int index = requests.getAndIncrement();
                int status = statuses.get(Math.min(index, statuses.size() - 1));
                if (status == -1) return; // Drop the connection before returning any HTTP status.
                if (status == 0) {
                    try { Thread.sleep(2_000); }
                    catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
                    return;
                }
                if ((status == 429 || status == 503) && retryAfter != null) {
                    exchange.getResponseHeaders().set("Retry-After", retryAfter);
                }
                exchange.getResponseHeaders().set("X-Goog-Request-Id", "12345678-1234-1234-1234-123456789123");
                String body = status == 200 || status == 201 ? """
                        {"modelVersion":"gemini-3.1-flash-lite","candidates":[{"finishReason":"STOP",
                          "content":{"parts":[{"text":"%s"}],"role":"model"}}],
                          "usageMetadata":{"promptTokenCount":15,"candidatesTokenCount":6,"totalTokenCount":21}}
                        """.formatted(status == 200 ? "{\\\"fullName\\\":\\\"Synthetic Applicant\\\"}" : "{")
                        : """
                        {"error":{"code":%d,"message":"private-provider-response-secret"}}
                        """.formatted(status);
                byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(status, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        server.start();
        var settings = new GeminiResumeSettings("gemini-3.1-flash-lite", Duration.ofSeconds(1), 40_000, 32_768, 4096, 1, 0.1);
        var transport = new GeminiTransport(metrics, dispatchBudget);
        client = GeminiResumeConfiguration.createClient("fake-loopback-key", settings,
                new ResumeParsingSettings(Duration.ofHours(24), Duration.ofMinutes(2),
                        Duration.ofSeconds(5), 3, ResumeParsingSettings.Provider.GEMINI),
                transport, "http://127.0.0.1:" + server.getAddress().getPort());
        generator = new GeminiResumeConfiguration().geminiResumeCandidateGenerator(client, settings, mapper, validator, metrics, transport);
    }

    public ResumeCandidateGenerator generator() { return generator; }

    public int requests() { return requests.get(); }

    public double dispatched() { return metrics.counter("resume.gemini.outbound").count(); }

    @Override
    public void close() throws Exception {
        server.stop(0);
        executor.shutdownNow();
        client.close();
        metrics.close();
    }
}
