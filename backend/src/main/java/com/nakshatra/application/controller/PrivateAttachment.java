package com.nakshatra.application.controller;

import com.nakshatra.common.response.ApiResponse;
import com.nakshatra.resume.service.ResumeService.Download;
import com.nakshatra.resume.service.ResumeStorageException;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.channels.Channels;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.springframework.core.annotation.Order;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@Order(0)
@RestControllerAdvice(basePackageClasses = PrivateAttachment.class)
public class PrivateAttachment {
    static void send(Download file, HttpServletResponse response) throws IOException {
        var metadata = file.metadata();
        response.setContentType(metadata.contentType());
        response.setContentLengthLong(metadata.sizeBytes());
        response.setHeader(HttpHeaders.CACHE_CONTROL, "private, no-store");
        response.setHeader("X-Content-Type-Options", "nosniff");
        response.setHeader(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                .filename(metadata.originalFilename(), StandardCharsets.UTF_8).build().toString());
        Channels.newInputStream(file.content()).transferTo(response.getOutputStream());
    }

    // PostgreSQL constraint details can include whole rows, including protected JSON.
    @ExceptionHandler({org.springframework.dao.DataAccessException.class, org.springframework.transaction.TransactionException.class})
    @ResponseStatus(HttpStatus.INTERNAL_SERVER_ERROR)
    public ApiResponse<Void> persistenceFailure() {
        org.slf4j.LoggerFactory.getLogger(PrivateAttachment.class).error("Application transaction failed");
        return ApiResponse.failure("Application transaction failed", List.of());
    }

    @ExceptionHandler(ResumeStorageException.class)
    @ResponseStatus(HttpStatus.SERVICE_UNAVAILABLE)
    public ApiResponse<Void> unavailable(ResumeStorageException failure) {
        return ApiResponse.failure(failure.getMessage(), List.of());
    }
}
