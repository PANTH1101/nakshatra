package com.nakshatra.job.controller;

import com.nakshatra.common.response.ApiResponse;
import com.nakshatra.job.dto.JobQuery;
import com.nakshatra.job.dto.JobResponse;
import com.nakshatra.job.dto.JobWrite;
import com.nakshatra.job.service.RecruiterJobService;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping(RecruiterJobController.PATH)
@PreAuthorize("hasRole('RECRUITER')")
public class RecruiterJobController {
    static final String PATH = "/api/v1/recruiter/jobs";
    private final RecruiterJobService jobs;

    public RecruiterJobController(RecruiterJobService jobs) {
        this.jobs = jobs;
    }

    @GetMapping
    public ApiResponse<JobResponse.Page<JobResponse.OwnedSummary>> list(@AuthenticationPrincipal UUID recruiter,
            @RequestParam MultiValueMap<String, String> parameters) {
        return ApiResponse.success("Jobs retrieved", jobs.list(recruiter, JobQuery.Owned.from(parameters)));
    }

    @GetMapping("/{jobId}")
    public ApiResponse<JobResponse.OwnedDetail> get(@AuthenticationPrincipal UUID recruiter, @PathVariable UUID jobId) {
        return ApiResponse.success("Job retrieved", jobs.get(recruiter, jobId));
    }

    @PostMapping
    public ResponseEntity<ApiResponse<JobResponse.OwnedDetail>> create(@AuthenticationPrincipal UUID recruiter,
            @Valid @RequestBody JobWrite data) {
        var job = jobs.create(recruiter, data);
        return ResponseEntity.created(URI.create(PATH + "/" + job.detail().id()))
                .body(ApiResponse.success("Draft created", job));
    }

    @PutMapping("/{jobId}")
    public ApiResponse<JobResponse.OwnedDetail> replace(@AuthenticationPrincipal UUID recruiter, @PathVariable UUID jobId,
            @Valid @RequestBody JobWrite data) {
        return ApiResponse.success("Job updated", jobs.replace(recruiter, jobId, data));
    }

    @PostMapping("/{jobId}/publish")
    public ApiResponse<JobResponse.OwnedDetail> publish(@AuthenticationPrincipal UUID recruiter, @PathVariable UUID jobId,
            @Valid @RequestBody JobWrite.Revision data) {
        return ApiResponse.success("Job published", jobs.publish(recruiter, jobId, data.expectedRevision()));
    }

    @PostMapping("/{jobId}/close")
    public ApiResponse<JobResponse.OwnedDetail> close(@AuthenticationPrincipal UUID recruiter, @PathVariable UUID jobId,
            @Valid @RequestBody JobWrite.Revision data) {
        return ApiResponse.success("Job closed", jobs.close(recruiter, jobId, data.expectedRevision()));
    }

    @DeleteMapping("/{jobId}")
    public ResponseEntity<Void> delete(@AuthenticationPrincipal UUID recruiter, @PathVariable UUID jobId,
            @RequestParam MultiValueMap<String, String> parameters) {
        jobs.deleteDraft(recruiter, jobId, JobQuery.deletionRevision(parameters));
        return ResponseEntity.noContent().build();
    }
}
