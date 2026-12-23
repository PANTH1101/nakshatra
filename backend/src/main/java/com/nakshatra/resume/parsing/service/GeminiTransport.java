package com.nakshatra.resume.parsing.service;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.concurrent.Semaphore;
import okhttp3.Call;
import okhttp3.Interceptor;
import okhttp3.OkHttpClient;
import okhttp3.Response;

/** Observes only metadata from the synchronous Gemini transport. */
public final class GeminiTransport {
    static final Duration MAX_RETRY_AFTER = Duration.ofMinutes(2);
    private final Counter dispatched;
    private final Semaphore dispatchBudget;
    private final ThreadLocal<Attempt> current = new ThreadLocal<>();

    public GeminiTransport(MeterRegistry metrics) {
        this(metrics, 0);
    }

    public GeminiTransport(MeterRegistry metrics, int benchmarkDispatchBudget) {
        if (benchmarkDispatchBudget < 0) throw new IllegalArgumentException("Invalid Gemini benchmark dispatch budget");
        this.dispatched = metrics.counter("resume.gemini.outbound");
        this.dispatchBudget = benchmarkDispatchBudget == 0 ? null
                : metrics.gauge("resume.gemini.benchmark.remaining", new Semaphore(benchmarkDispatchBudget),
                        Semaphore::availablePermits);
    }

    public OkHttpClient client(Duration timeout) {
        return new OkHttpClient.Builder()
                .callTimeout(timeout)
                .connectTimeout(Duration.ZERO)
                .readTimeout(Duration.ZERO)
                .writeTimeout(Duration.ZERO)
                .retryOnConnectionFailure(false)
                .followRedirects(false)
                .followSslRedirects(false)
                .addInterceptor(this::captureCall)
                .addNetworkInterceptor(this::dispatchOnce)
                .build();
    }

    private Response captureCall(Interceptor.Chain chain) throws IOException {
        var attempt = requireAttempt();
        attempt.call = chain.call();
        return chain.proceed(chain.request());
    }

    private Response dispatchOnce(Interceptor.Chain chain) throws IOException {
        var attempt = requireAttempt();
        // Client policies can still initiate a protocol follow-up (for example HTTP 503 + Retry-After: 0).
        if (attempt.sent) throw new IOException("Gemini transport replay suppressed");
        if (dispatchBudget != null && !dispatchBudget.tryAcquire()) throw new DispatchBudgetExhausted();
        attempt.sent = true;
        dispatched.increment();
        var response = chain.proceed(chain.request());
        attempt.status = response.code();
        if (response.code() == 429 || response.code() == 503) {
            attempt.retryAfter = retryAfter(response.header("Retry-After"), Instant.now());
        }
        String requestId = response.header("x-goog-request-id");
        if (requestId != null && requestId.matches("(?i)[a-f0-9]{16,64}|[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}")) {
            attempt.requestId = requestId;
        }
        // Suppress OkHttp's immediate 503 replay while returning the original status to the SDK.
        if (response.code() == 503 && "0".equals(response.header("Retry-After"))) {
            return response.newBuilder().removeHeader("Retry-After").build();
        }
        return response;
    }

    private Attempt requireAttempt() throws IOException {
        var attempt = current.get();
        if (attempt == null) throw new IOException("Missing Gemini transport scope");
        return attempt;
    }

    static final class DispatchBudgetExhausted extends IOException {
        DispatchBudgetExhausted() { super("Gemini benchmark dispatch budget exhausted"); }
    }

    Attempt begin(Duration timeout) {
        if (current.get() != null) throw new IllegalStateException("Nested Gemini transport scope");
        var attempt = new Attempt(timeout);
        current.set(attempt);
        return attempt;
    }

    /** A delay beyond the supported window is represented by a sentinel, not an early retry. */
    static Duration retryAfter(String header, Instant now) {
        if (header == null) return null;
        String value = header.strip();
        if (value.matches("[0-9]+")) {
            try {
                return clamp(Duration.ofSeconds(Long.parseLong(value)));
            } catch (NumberFormatException tooLarge) {
                return MAX_RETRY_AFTER.plusSeconds(1);
            }
        }
        if (value.length() > 64) return null;
        try {
            var delay = Duration.between(now, ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant());
            return delay.isNegative() ? Duration.ZERO : clamp(delay);
        } catch (DateTimeParseException invalid) {
            return null;
        }
    }

    private static Duration clamp(Duration delay) {
        return delay.compareTo(MAX_RETRY_AFTER) > 0 ? MAX_RETRY_AFTER.plusSeconds(1) : delay;
    }

    public record Observation(Integer status, Duration retryAfter, String requestId,
            long elapsedMs, long timeoutMs, boolean deadlineObserved, boolean dispatched,
            Integer inputTokens, Integer outputTokens) {}

    final class Attempt implements AutoCloseable {
        private final long started = System.nanoTime();
        private final Duration timeout;
        private Call call;
        private boolean sent;
        private Integer status;
        private Duration retryAfter;
        private String requestId;
        private Integer inputTokens;
        private Integer outputTokens;
        private long elapsedNanos = -1;

        private Attempt(Duration timeout) { this.timeout = timeout; }

        void stop(Integer input, Integer output) {
            elapsedNanos = System.nanoTime() - started;
            inputTokens = input;
            outputTokens = output;
        }

        Observation snapshot() {
            long elapsed = elapsedNanos < 0 ? System.nanoTime() - started : elapsedNanos;
            return new Observation(status, retryAfter, requestId, Duration.ofNanos(elapsed).toMillis(), timeout.toMillis(),
                    call != null && call.isCanceled() && elapsed >= timeout.toNanos(), sent, inputTokens, outputTokens);
        }

        @Override
        public void close() { current.remove(); }
    }
}
