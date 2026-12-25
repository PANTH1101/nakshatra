package com.nakshatra.job.controller;

import com.nakshatra.common.response.ApiResponse;
import com.nakshatra.job.dto.JobQuery;
import com.nakshatra.job.dto.JobResponse;
import com.nakshatra.job.service.JobDiscoveryService;
import java.util.UUID;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/jobs")
public class PublicJobController {
    private final JobDiscoveryService jobs;

    public PublicJobController(JobDiscoveryService jobs) {
        this.jobs = jobs;
    }

    @GetMapping
    public ApiResponse<JobResponse.Page<JobResponse.Summary>> list(@RequestParam MultiValueMap<String, String> parameters) {
        return ApiResponse.success("Jobs retrieved", jobs.list(JobQuery.Discovery.from(parameters)));
    }

    @GetMapping("/{jobId}")
    public ApiResponse<JobResponse.Detail> get(@PathVariable UUID jobId) {
        return ApiResponse.success("Job retrieved", jobs.get(jobId));
    }
}
