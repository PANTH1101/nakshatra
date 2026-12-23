package com.nakshatra.resume.parsing.controller;

import com.nakshatra.applicant.dto.ProfileData;
import com.nakshatra.resume.parsing.ResumeParsingTiming;
import com.nakshatra.common.response.ApiResponse;
import com.nakshatra.resume.parsing.dto.ConfirmResumeParseRequest;
import com.nakshatra.resume.parsing.dto.ResumeParseJob;
import com.nakshatra.resume.parsing.service.ResumeParsingService;
import com.nakshatra.resume.storage.ResumeStorageEnabled;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@ResumeStorageEnabled
@RequestMapping("/api/v1/applicant/resumes/{resumeId}/versions/{versionId}/parses")
@PreAuthorize("hasRole('APPLICANT')")
public class ResumeParsingController {
    private static final Logger log = LoggerFactory.getLogger(ResumeParsingController.class);
    private final ResumeParsingService parsing;

    public ResumeParsingController(ResumeParsingService parsing) {
        this.parsing = parsing;
    }

    @PostMapping
    public ResponseEntity<ApiResponse<ResumeParseJob>> start(@AuthenticationPrincipal UUID owner,
            @PathVariable UUID resumeId, @PathVariable UUID versionId,
            @RequestBody(required = false) StartRequest request) {
        var job = parsing.start(owner, resumeId, versionId, request == null ? null : request.consentVersion());
        var location = URI.create("/api/v1/applicant/resumes/" + resumeId + "/versions/" + versionId + "/parses/" + job.id());
        return ResponseEntity.accepted().location(location).cacheControl(CacheControl.noStore())
                .body(ApiResponse.success("Resume parsing job accepted", job));
    }

    public record StartRequest(String consentVersion) {}

    public record Disclosure(String consentVersion, String text) {}

    @GetMapping("/disclosure")
    public ApiResponse<Disclosure> disclosure() {
        return ApiResponse.success("Resume parsing disclosure", new Disclosure(
                ResumeParsingService.GEMINI_DISCLOSURE_VERSION, ResumeParsingService.GEMINI_DISCLOSURE));
    }

    @GetMapping("/{parseId}")
    public ResponseEntity<ApiResponse<ResumeParseJob>> get(@AuthenticationPrincipal UUID owner,
            @PathVariable UUID resumeId, @PathVariable UUID versionId, @PathVariable UUID parseId) {
        long started = System.nanoTime();
        try {
            var job = parsing.get(owner, resumeId, versionId, parseId);
            log.debug("resume_parse_status jobId={} status={} elapsedMs={}", parseId, job.status(),
                    ResumeParsingTiming.elapsedMillis(started));
            return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                    .body(ApiResponse.success("Resume parsing job retrieved", job));
        } catch (RuntimeException failure) {
            log.debug("resume_parse_status jobId={} status=REQUEST_FAILED elapsedMs={}", parseId,
                    ResumeParsingTiming.elapsedMillis(started));
            throw failure;
        }
    }

    @PostMapping("/{parseId}/confirm")
    public ResponseEntity<ApiResponse<ProfileData>> confirm(@AuthenticationPrincipal UUID owner,
            @PathVariable UUID resumeId, @PathVariable UUID versionId, @PathVariable UUID parseId,
            @Valid @RequestBody ConfirmResumeParseRequest request) {
        var profile = parsing.confirm(owner, resumeId, versionId, parseId, request);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(ApiResponse.success("Resume parsing job confirmed", profile));
    }

    @DeleteMapping("/{parseId}")
    public ResponseEntity<ApiResponse<Void>> discard(@AuthenticationPrincipal UUID owner,
            @PathVariable UUID resumeId, @PathVariable UUID versionId, @PathVariable UUID parseId) {
        if (parsing.discard(owner, resumeId, versionId, parseId)) {
            return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                    .body(ApiResponse.success("Resume parsing job discarded", null));
        }
        return ResponseEntity.status(HttpStatus.CONFLICT).cacheControl(CacheControl.noStore())
                .body(ApiResponse.failure("Resume parsing job can no longer be discarded", List.of()));
    }
}
