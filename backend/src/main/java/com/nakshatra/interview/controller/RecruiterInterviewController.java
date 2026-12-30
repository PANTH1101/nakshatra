package com.nakshatra.interview.controller;

import com.nakshatra.application.service.InterviewAccess.Owner;
import com.nakshatra.common.response.ApiResponse;
import com.nakshatra.interview.dto.InterviewQuery;
import com.nakshatra.interview.dto.InterviewRequest;
import com.nakshatra.interview.dto.InterviewRequest.Command;
import com.nakshatra.interview.dto.InterviewResponse.Detail;
import com.nakshatra.interview.dto.InterviewResponse.Summary;
import com.nakshatra.interview.service.InterviewCommands;
import com.nakshatra.interview.service.InterviewQueries;
import com.nakshatra.job.dto.JobResponse.Page;
import com.nakshatra.interview.dto.InterviewResponse.Scheduling;
import java.net.URI;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/recruiter")
@PreAuthorize("hasRole('RECRUITER')")
public class RecruiterInterviewController {
    private final InterviewQueries queries;
    private final InterviewCommands commands;
    private final InterviewRequest requests;

    public RecruiterInterviewController(InterviewQueries queries, InterviewCommands commands,
            InterviewRequest requests) {
        this.queries = queries;
        this.commands = commands;
        this.requests = requests;
    }

    @GetMapping("/interviews")
    public ApiResponse<Page<Summary>> list(@AuthenticationPrincipal UUID actor,
            @RequestParam MultiValueMap<String,String> params) {
        var filter = InterviewQuery.parse(params,true,false);
        return ApiResponse.success("Interviews retrieved", queries.list(new Owner(actor,true),filter));
    }

    @GetMapping("/interviews/{interviewId}")
    public ApiResponse<Detail> detail(@AuthenticationPrincipal UUID actor, @PathVariable UUID interviewId,
            @RequestParam MultiValueMap<String, String> params) {
        InterviewQuery.requireEmpty(params);
        return ApiResponse.success("Interview retrieved", queries.detail(new Owner(actor,true),interviewId));
    }

    @GetMapping("/jobs/{jobId}/applications/{applicationId}/interviews")
    public ApiResponse<Scheduling> rounds(@AuthenticationPrincipal UUID actor, @PathVariable UUID jobId,
            @PathVariable UUID applicationId, @RequestParam MultiValueMap<String,String> params) {
        var filter = InterviewQuery.parse(params,true,true);
        var page = queries.eligibility(new Owner(actor,true),jobId, applicationId,filter);
        return ApiResponse.success("Interview rounds retrieved",page);
    }

    @PostMapping(path="/jobs/{jobId}/applications/{applicationId}/interviews", consumes="application/json")
    public ResponseEntity<ApiResponse<Detail>> schedule(@AuthenticationPrincipal UUID actor, @PathVariable UUID jobId,
            @PathVariable UUID applicationId, @RequestBody byte[] body, @RequestParam MultiValueMap<String, String> params) {
        InterviewQuery.requireEmpty(params);
        var result = commands.create(actor,jobId,applicationId,requests.invitation(body));
        return ResponseEntity.created(URI.create("/api/v1/recruiter/interviews/" + result.summary().id()))
                .body(ApiResponse.success("Interview scheduled",result));
    }

    @PatchMapping(path="/interviews/{interviewId}/reschedule", consumes="application/json")
    public ApiResponse<Detail> reschedule(@AuthenticationPrincipal UUID actor, @PathVariable UUID interviewId,
            @RequestBody byte[] body, @RequestParam MultiValueMap<String, String> params) {
        InterviewQuery.requireEmpty(params);
        return decide(actor,interviewId,Command.REPLACE,body);
    }

    @PatchMapping(path="/interviews/{interviewId}/decline-request", consumes="application/json")
    public ApiResponse<Detail> declineRequest(@AuthenticationPrincipal UUID actor, @PathVariable UUID interviewId,
            @RequestBody byte[] body, @RequestParam MultiValueMap<String, String> params) {
        InterviewQuery.requireEmpty(params);
        return decide(actor,interviewId,Command.KEEP,body);
    }

    @PatchMapping(path="/interviews/{interviewId}/cancel", consumes="application/json")
    public ApiResponse<Detail> cancel(@AuthenticationPrincipal UUID actor, @PathVariable UUID interviewId,
            @RequestBody byte[] body, @RequestParam MultiValueMap<String, String> params) {
        InterviewQuery.requireEmpty(params);
        return decide(actor,interviewId,Command.CANCEL,body);
    }

    @PatchMapping(path="/interviews/{interviewId}/outcome", consumes="application/json")
    public ApiResponse<Detail> outcome(@AuthenticationPrincipal UUID actor, @PathVariable UUID interviewId,
            @RequestBody byte[] body, @RequestParam MultiValueMap<String, String> params) {
        InterviewQuery.requireEmpty(params);
        return decide(actor,interviewId,Command.OUTCOME,body);
    }

    private ApiResponse<Detail> decide(UUID actor, UUID id, Command command, byte[] body) {
        var detail = commands.apply(new Owner(actor,true),id,requests.decision(command,body));
        return ApiResponse.success("Interview updated",detail);
    }
}
