package com.nakshatra.application.controller;

import com.nakshatra.application.dto.ApplicationRequest.*;
import com.nakshatra.application.dto.ApplicationResponse.Detail;
import com.nakshatra.application.dto.ApplicationResponse.Summary;
import com.nakshatra.application.repository.ApplicationRepository.Scope;
import com.nakshatra.application.service.ApplicationService;
import com.nakshatra.common.response.ApiResponse;
import com.nakshatra.job.dto.JobResponse.Page;
import com.nakshatra.resume.storage.ResumeStorageEnabled;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import java.io.IOException;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.*;

@RestController
@ResumeStorageEnabled
@RequestMapping("/api/v1/recruiter/jobs/{jobId}/applications")
@PreAuthorize("hasRole('RECRUITER')")
public class RecruiterApplicationController {
    private final ApplicationService applications;

    public RecruiterApplicationController(ApplicationService applications) {
        this.applications = applications;
    }

    @GetMapping
    public ApiResponse<Page<Summary>> list(@AuthenticationPrincipal UUID actor, @PathVariable UUID jobId,
                                            @RequestParam MultiValueMap<String, String> parameters) {
        return ApiResponse.success("Applications retrieved",
                applications.list(new Scope(actor, jobId), Query.parse(parameters, true)));
    }

    @GetMapping("/{applicationId}")
    public ApiResponse<Detail> detail(@AuthenticationPrincipal UUID actor, @PathVariable UUID jobId,
                                      @PathVariable UUID applicationId) {
        return ApiResponse.success("Application retrieved", applications.get(new Scope(actor, jobId), applicationId));
    }

    @PatchMapping("/{applicationId}/status")
    public ApiResponse<Detail> review(@AuthenticationPrincipal UUID actor, @PathVariable UUID jobId,
                                      @PathVariable UUID applicationId, @Valid @RequestBody Review request) {
        return ApiResponse.success("Application updated", applications.transition(new Scope(actor, jobId), applicationId,
                request.expectedRevision(), request.status()));
    }

    @GetMapping("/{applicationId}/resume")
    public void download(@AuthenticationPrincipal UUID actor, @PathVariable UUID jobId,
                         @PathVariable UUID applicationId, HttpServletResponse response) throws IOException {
        try (var file = applications.download(new Scope(actor, jobId), applicationId)) {
            PrivateAttachment.send(file, response);
        }
    }
}
