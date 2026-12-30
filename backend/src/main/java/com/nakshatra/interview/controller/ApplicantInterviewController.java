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
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/applicant")
@PreAuthorize("hasRole('APPLICANT')")
public class ApplicantInterviewController {
    private final InterviewQueries queries;
    private final InterviewCommands commands;
    private final InterviewRequest requests;

    public ApplicantInterviewController(InterviewQueries queries, InterviewCommands commands,
            InterviewRequest requests) {
        this.queries = queries;
        this.commands = commands;
        this.requests = requests;
    }

    @GetMapping("/interviews")
    public ApiResponse<Page<Summary>> list(@AuthenticationPrincipal UUID actor,
            @RequestParam MultiValueMap<String,String> params) {
        var filter = InterviewQuery.parse(params,false,false);
        return ApiResponse.success("Interviews retrieved", queries.list(new Owner(actor,false),filter));
    }

    @GetMapping("/interviews/{interviewId}")
    public ApiResponse<Detail> detail(@AuthenticationPrincipal UUID actor, @PathVariable UUID interviewId,
            @RequestParam MultiValueMap<String, String> params) {
        InterviewQuery.requireEmpty(params);
        return ApiResponse.success("Interview retrieved", queries.detail(new Owner(actor,false),interviewId));
    }

    @GetMapping("/applications/{applicationId}/interviews")
    public ApiResponse<Page<Summary>> rounds(@AuthenticationPrincipal UUID actor,
            @PathVariable UUID applicationId, @RequestParam MultiValueMap<String,String> params) {
        var filter = InterviewQuery.parse(params,false,true);
        var page = queries.history(new Owner(actor,false), applicationId,filter);
        return ApiResponse.success("Interview rounds retrieved",page);
    }

    @PatchMapping(path="/interviews/{interviewId}/response", consumes="application/json")
    public ApiResponse<Detail> response(@AuthenticationPrincipal UUID actor, @PathVariable UUID interviewId,
            @RequestBody byte[] body, @RequestParam MultiValueMap<String, String> params) {
        InterviewQuery.requireEmpty(params);
        return decide(actor,interviewId,Command.RESPONSE,body);
    }

    @PatchMapping(path="/interviews/{interviewId}/reschedule-request", consumes="application/json")
    public ApiResponse<Detail> rescheduleRequest(@AuthenticationPrincipal UUID actor, @PathVariable UUID interviewId,
            @RequestBody byte[] body, @RequestParam MultiValueMap<String, String> params) {
        InterviewQuery.requireEmpty(params);
        return decide(actor,interviewId,Command.REQUEST,body);
    }

    @PatchMapping(path="/interviews/{interviewId}/cancel", consumes="application/json")
    public ApiResponse<Detail> cancel(@AuthenticationPrincipal UUID actor, @PathVariable UUID interviewId,
            @RequestBody byte[] body, @RequestParam MultiValueMap<String, String> params) {
        InterviewQuery.requireEmpty(params);
        return decide(actor,interviewId,Command.CANCEL,body);
    }

    private ApiResponse<Detail> decide(UUID actor, UUID id, Command command, byte[] body) {
        var detail = commands.apply(new Owner(actor,false),id,requests.decision(command,body));
        return ApiResponse.success("Interview updated",detail);
    }
}
