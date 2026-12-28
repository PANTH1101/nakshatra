package com.nakshatra.application.controller;

import com.nakshatra.application.dto.ApplicationRequest.*;
import com.nakshatra.application.dto.ApplicationResponse.Detail;
import com.nakshatra.application.dto.ApplicationResponse.Summary;
import com.nakshatra.application.repository.ApplicationRepository.Scope;
import com.nakshatra.application.service.ApplicationService;
import com.nakshatra.application.entity.ApplicationStatus;
import com.nakshatra.application.service.SubmissionService;
import com.nakshatra.job.dto.JobWrite;
import java.net.URI;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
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
@RequestMapping("/api/v1/applicant")
@PreAuthorize("hasRole('APPLICANT')")
public class ApplicantApplicationController {
    private final ApplicationService applications;
    private final SubmissionService submissions;

    public ApplicantApplicationController(ApplicationService applications, SubmissionService submissions) {
        this.applications = applications;
        this.submissions = submissions;
    }

    @PostMapping("/jobs/{jobId}/applications")
    public ResponseEntity<ApiResponse<Detail>> submit(@AuthenticationPrincipal UUID actor, @PathVariable UUID jobId,
                                                       @Valid @RequestBody Submit request) {
        var result = submissions.submit(actor, jobId, request);
        return ResponseEntity.created(URI.create("/api/v1/applicant/applications/" + result.id()))
                .body(ApiResponse.success("Application submitted", result));
    }

    public record ApplicationReference(UUID applicationId) {}

    @GetMapping("/jobs/{jobId}/application")
    public ResponseEntity<ApiResponse<ApplicationReference>> existingApplication(@AuthenticationPrincipal UUID actor,
                                                                                 @PathVariable UUID jobId) {
        var reference = new ApplicationReference(applications.existingApplication(actor, jobId));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(ApiResponse.success("Application lookup complete", reference));
    }

    @GetMapping("/applications")
    public ApiResponse<Page<Summary>> list(@AuthenticationPrincipal UUID actor,
                                            @RequestParam MultiValueMap<String, String> parameters) {
        return ApiResponse.success("Applications retrieved",
                applications.list(new Scope(actor, null), Query.parse(parameters, false)));
    }

    @GetMapping("/applications/{applicationId}")
    public ApiResponse<Detail> detail(@AuthenticationPrincipal UUID actor,
                                      @PathVariable UUID applicationId) {
        return ApiResponse.success("Application retrieved", applications.get(new Scope(actor, null), applicationId));
    }

    @PostMapping("/applications/{applicationId}/withdraw")
    public ApiResponse<Detail> withdraw(@AuthenticationPrincipal UUID actor,
                                      @PathVariable UUID applicationId, @Valid @RequestBody JobWrite.Revision request) {
        return ApiResponse.success("Application updated", applications.transition(new Scope(actor, null), applicationId,
                request.expectedRevision(), ApplicationStatus.WITHDRAWN));
    }

    @GetMapping("/applications/{applicationId}/resume")
    public void download(@AuthenticationPrincipal UUID actor,
                         @PathVariable UUID applicationId, HttpServletResponse response) throws IOException {
        try (var file = applications.download(new Scope(actor, null), applicationId)) {
            PrivateAttachment.send(file, response);
        }
    }
}
