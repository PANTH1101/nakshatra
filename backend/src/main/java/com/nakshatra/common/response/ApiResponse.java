package com.nakshatra.common.response;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
import java.util.List;

@JsonInclude(JsonInclude.Include.NON_EMPTY)
public record ApiResponse<T>(boolean success, String message, T data, Instant timestamp, List<ApiError> errors) {
    public static <T> ApiResponse<T> success(String message, T data) {
        return new ApiResponse<>(true, message, data, Instant.now(), List.of());
    }
    public static ApiResponse<Void> failure(String message, List<ApiError> errors) {
        return new ApiResponse<>(false, message, null, Instant.now(), errors);
    }
}
