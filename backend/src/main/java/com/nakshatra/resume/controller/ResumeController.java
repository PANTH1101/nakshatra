package com.nakshatra.resume.controller;

import com.nakshatra.common.response.ApiResponse;
import com.nakshatra.resume.dto.ResumeMetadata;
import com.nakshatra.resume.dto.ResumeMetadata.Detail;
import com.nakshatra.resume.dto.ResumeMetadata.Version;
import com.nakshatra.resume.service.ResumeService;
import com.nakshatra.resume.service.ResumeStorageException;
import com.nakshatra.resume.service.ResumeUploadValidator;
import com.nakshatra.resume.service.ResumeUploadValidator.Upload;
import java.io.IOException;
import java.nio.channels.Channels;
import jakarta.servlet.http.HttpServletResponse;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import com.nakshatra.resume.storage.ResumeStorageEnabled;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController
@ResumeStorageEnabled
@RequestMapping("/api/v1/applicant/resumes")
@PreAuthorize("hasRole('APPLICANT')")
public class ResumeController {
    private final ResumeService resumes;
    private final ResumeUploadValidator validator;

    public ResumeController(ResumeService resumes, ResumeUploadValidator validator) {
        this.resumes = resumes;
        this.validator = validator;
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<Detail> create(@AuthenticationPrincipal UUID owner, @RequestPart MultipartFile file,
            @RequestParam(required = false) String displayName) {
        return ApiResponse.success("Resume uploaded", resumes.create(owner, displayName, validate(file)));
    }

    public record ResumeList(List<ResumeMetadata> resumes) {}

    @GetMapping
    public ApiResponse<ResumeList> list(@AuthenticationPrincipal UUID owner) {
        return ApiResponse.success("Resumes retrieved", new ResumeList(resumes.list(owner)));
    }

    @GetMapping("/{resumeId}")
    public ApiResponse<Detail> detail(@AuthenticationPrincipal UUID owner, @PathVariable UUID resumeId) {
        return ApiResponse.success("Resume retrieved", resumes.detail(owner, resumeId));
    }

    @PostMapping(value = "/{resumeId}/versions", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<Version> append(@AuthenticationPrincipal UUID owner, @PathVariable UUID resumeId,
            @RequestPart MultipartFile file) {
        return ApiResponse.success("Resume version uploaded", resumes.append(owner, resumeId, validate(file)));
    }

    @GetMapping("/{resumeId}/versions/{versionId}/download")
    public void download(@AuthenticationPrincipal UUID owner, @PathVariable UUID resumeId,
            @PathVariable UUID versionId, HttpServletResponse response) throws IOException {
        try (var result = resumes.download(owner, resumeId, versionId)) {
            var metadata = result.metadata();
            response.setContentType(metadata.contentType());
            response.setContentLengthLong(metadata.sizeBytes());
            response.setHeader(HttpHeaders.CACHE_CONTROL, CacheControl.noStore().getHeaderValue());
            response.setHeader(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                    .filename(metadata.originalFilename(), StandardCharsets.UTF_8).build().toString());
            Channels.newInputStream(result.content()).transferTo(response.getOutputStream());
        }
    }

    @PutMapping("/{resumeId}/default")
    public ApiResponse<Void> prefer(@AuthenticationPrincipal UUID owner, @PathVariable UUID resumeId) {
        resumes.prefer(owner, resumeId);
        return ApiResponse.success("Preferred resume updated", null);
    }

    @DeleteMapping("/{resumeId}")
    public ApiResponse<Void> delete(@AuthenticationPrincipal UUID owner, @PathVariable UUID resumeId) {
        resumes.delete(owner, resumeId);
        return ApiResponse.success("Resume deleted", null);
    }

    @ExceptionHandler(ResumeStorageException.class)
    @ResponseStatus(HttpStatus.SERVICE_UNAVAILABLE)
    public ApiResponse<Void> storageUnavailable(ResumeStorageException failure) {
        return ApiResponse.failure(failure.getMessage(), List.of());
    }

    private Upload validate(MultipartFile file) {
        try {
            return validator.validate(file);
        } catch (IOException failure) {
            throw new ResumeStorageException(failure);
        }
    }
}
