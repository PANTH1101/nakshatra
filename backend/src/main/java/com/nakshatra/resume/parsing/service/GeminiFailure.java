package com.nakshatra.resume.parsing.service;

import static com.nakshatra.resume.parsing.dto.ResumeParseFailure.*;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.google.genai.errors.ApiException;
import com.nakshatra.resume.parsing.dto.ResumeParseFailure;
import java.io.IOException;
import java.net.SocketTimeoutException;
import java.net.http.HttpConnectTimeoutException;
import java.util.Collections;
import java.util.IdentityHashMap;

record GeminiFailure(ResumeParseFailure code, Category category, Integer status) {
    enum Category {
        RATE_LIMITED, UPSTREAM_SERVICE_UNAVAILABLE, UPSTREAM_SERVER_ERROR, UPSTREAM_REQUEST_TIMEOUT,
        CONNECTION_TIMEOUT, READ_TIMEOUT, NETWORK_TIMEOUT, GENERATION_DEADLINE_EXCEEDED, NETWORK_CONNECTION_FAILURE,
        AUTHENTICATION_FAILURE, ACCESS_DENIED, PROVIDER_CONFIGURATION_FAILURE, UNKNOWN_PROVIDER_FAILURE, INVALID_RESPONSE,
        LOCAL_CAPACITY, INSUFFICIENT_LEASE_BUDGET, DISPATCH_BUDGET_EXHAUSTED
    }

    static GeminiFailure classify(Throwable error, GeminiTransport.Observation observed) {
        Integer status = observed.status();
        boolean invalidResponse = false, io = false, timeout = false, connectTimeout = false;
        var seen = Collections.newSetFromMap(new IdentityHashMap<Throwable, Boolean>());
        for (Throwable cause = error; cause != null && seen.add(cause); cause = cause.getCause()) {
            if (cause instanceof GeminiTransport.DispatchBudgetExhausted) {
                return new GeminiFailure(PROVIDER_CONFIGURATION, Category.DISPATCH_BUDGET_EXHAUSTED, null);
            }
            if (status == null && cause instanceof ApiException api) {
                int code = api.code();
                if (code >= 100 && code <= 599) status = code;
            }
            invalidResponse |= cause instanceof JsonProcessingException;
            io |= cause instanceof IOException;
            timeout |= cause instanceof SocketTimeoutException || cause instanceof java.net.http.HttpTimeoutException;
            connectTimeout |= cause instanceof HttpConnectTimeoutException;
        }
        if (status != null && status >= 300) {
            return switch (status) {
                case 429 -> new GeminiFailure(PROVIDER_UNAVAILABLE, Category.RATE_LIMITED, status);
                case 503 -> new GeminiFailure(PROVIDER_UNAVAILABLE, Category.UPSTREAM_SERVICE_UNAVAILABLE, status);
                case 408 -> new GeminiFailure(PROVIDER_UNAVAILABLE, Category.UPSTREAM_REQUEST_TIMEOUT, status);
                case 401 -> new GeminiFailure(PROVIDER_CONFIGURATION, Category.AUTHENTICATION_FAILURE, status);
                case 403 -> new GeminiFailure(PROVIDER_CONFIGURATION, Category.ACCESS_DENIED, status);
                default -> status >= 500
                        ? new GeminiFailure(PROVIDER_UNAVAILABLE, Category.UPSTREAM_SERVER_ERROR, status)
                        : new GeminiFailure(PROVIDER_CONFIGURATION, Category.PROVIDER_CONFIGURATION_FAILURE, status);
            };
        }
        if (invalidResponse) return new GeminiFailure(INVALID_PROVIDER_OUTPUT, Category.INVALID_RESPONSE, status);
        if (io && observed.deadlineObserved()) {
            return new GeminiFailure(PROVIDER_UNAVAILABLE, Category.GENERATION_DEADLINE_EXCEEDED, status);
        }
        if (timeout) {
            var category = connectTimeout ? Category.CONNECTION_TIMEOUT
                    : status != null ? Category.READ_TIMEOUT : Category.NETWORK_TIMEOUT;
            return new GeminiFailure(PROVIDER_UNAVAILABLE, category, status);
        }
        if (io) return new GeminiFailure(PROVIDER_UNAVAILABLE, Category.NETWORK_CONNECTION_FAILURE, status);
        return new GeminiFailure(INVALID_PROVIDER_OUTPUT, Category.UNKNOWN_PROVIDER_FAILURE, status);
    }
}
