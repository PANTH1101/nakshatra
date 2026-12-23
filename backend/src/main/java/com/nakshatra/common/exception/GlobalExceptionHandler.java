package com.nakshatra.common.exception;

import com.nakshatra.common.response.ApiError;
import com.nakshatra.common.response.ApiResponse;
import jakarta.validation.ConstraintViolationException;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.validation.FieldError;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.resource.NoResourceFoundException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

@RestControllerAdvice
public class GlobalExceptionHandler {
    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);
    @ExceptionHandler(ResourceNotFoundException.class)
    ResponseEntity<ApiResponse<Void>> notFound(ResourceNotFoundException exception) { return response(HttpStatus.NOT_FOUND, exception.getMessage(), List.of()); }
    @ExceptionHandler(InvalidRequestException.class)
    ResponseEntity<ApiResponse<Void>> invalidRequest(InvalidRequestException exception) { return response(HttpStatus.BAD_REQUEST, exception.getMessage(), List.of()); }
    @ExceptionHandler(ConflictException.class)
    ResponseEntity<ApiResponse<Void>> conflict(ConflictException exception) {
        return response(HttpStatus.CONFLICT, exception.getMessage(), List.of());
    }
    @ExceptionHandler(UnauthorizedException.class)
    ResponseEntity<ApiResponse<Void>> unauthorized(UnauthorizedException exception) { return response(HttpStatus.UNAUTHORIZED, exception.getMessage(), List.of()); }
    @ExceptionHandler(AccessDeniedException.class)
    ResponseEntity<ApiResponse<Void>> accessDenied(AccessDeniedException exception) { return response(HttpStatus.FORBIDDEN, "Access denied", List.of()); }
    @ExceptionHandler(MethodArgumentNotValidException.class)
    ResponseEntity<ApiResponse<Void>> validation(MethodArgumentNotValidException exception) {
        var errors = exception.getBindingResult().getFieldErrors().stream().map(this::toApiError).toList();
        return response(HttpStatus.BAD_REQUEST, "Validation failed", errors);
    }
    @ExceptionHandler(ConstraintViolationException.class)
    ResponseEntity<ApiResponse<Void>> constraintViolation(ConstraintViolationException exception) {
        var errors = exception.getConstraintViolations().stream().map(v -> new ApiError(v.getPropertyPath().toString(), v.getMessage())).toList();
        return response(HttpStatus.BAD_REQUEST, "Validation failed", errors);
    }
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    ResponseEntity<ApiResponse<Void>> typeMismatch(MethodArgumentTypeMismatchException exception) { return response(HttpStatus.BAD_REQUEST, "Invalid value for '%s'".formatted(exception.getName()), List.of()); }
    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ApiResponse<Void>> malformedJson(HttpMessageNotReadableException exception) { return response(HttpStatus.BAD_REQUEST, "Malformed JSON request", List.of()); }
    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    ResponseEntity<ApiResponse<Void>> methodNotSupported(HttpRequestMethodNotSupportedException exception) { return response(HttpStatus.METHOD_NOT_ALLOWED, "HTTP method is not supported", List.of()); }
    @ExceptionHandler(NoResourceFoundException.class)
    ResponseEntity<ApiResponse<Void>> missingRoute(NoResourceFoundException exception) {
        return response(HttpStatus.NOT_FOUND, "Resource not found", List.of());
    }
    @ExceptionHandler(MaxUploadSizeExceededException.class)
    ResponseEntity<ApiResponse<Void>> uploadTooLarge() {
        return response(HttpStatus.PAYLOAD_TOO_LARGE, "Upload exceeds the maximum size", List.of());
    }
    @ExceptionHandler(MultipartException.class)
    ResponseEntity<ApiResponse<Void>> malformedUpload() {
        return response(HttpStatus.BAD_REQUEST, "Malformed multipart upload", List.of());
    }
    @ExceptionHandler(MissingServletRequestPartException.class)
    ResponseEntity<ApiResponse<Void>> missingUploadPart() {
        return response(HttpStatus.BAD_REQUEST, "Required upload part missing", List.of());
    }
    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    ResponseEntity<ApiResponse<Void>> unsupportedMediaType() {
        return response(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "Unsupported request content type", List.of());
    }
    @ExceptionHandler(Exception.class)
    ResponseEntity<ApiResponse<Void>> unexpected(Exception exception) {
        log.error("Unhandled request failure", exception);
        return response(HttpStatus.INTERNAL_SERVER_ERROR, "An unexpected error occurred", List.of());
    }
    private ApiError toApiError(FieldError error) { return new ApiError(error.getField(), error.getDefaultMessage()); }
    private ResponseEntity<ApiResponse<Void>> response(HttpStatus status, String message, List<ApiError> errors) { return ResponseEntity.status(status).body(ApiResponse.failure(message, errors)); }
}
