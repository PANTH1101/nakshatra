package com.nakshatra.offer.controller;

import com.nakshatra.application.service.InterviewAccess.Owner;
import com.nakshatra.common.response.ApiResponse;
import com.nakshatra.job.dto.JobResponse.Page;
import com.nakshatra.offer.dto.OfferQuery;
import com.nakshatra.offer.dto.OfferRequest;
import com.nakshatra.offer.dto.OfferResponse.*;
import com.nakshatra.offer.service.OfferQueries;
import com.nakshatra.offer.service.OfferService;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/applicant")
@PreAuthorize("hasRole('APPLICANT')")
public class ApplicantOfferController {
    private final OfferQueries queries;
    private final OfferService service;
    private final OfferRequest requests;

    public ApplicantOfferController(OfferQueries queries, OfferService service, OfferRequest requests) {
        this.queries = queries;
        this.service = service;
        this.requests = requests;
    }

    @GetMapping("/offers")
    public ApiResponse<Page<Summary>> list(@AuthenticationPrincipal UUID actor,
                                           @RequestParam MultiValueMap<String,String> params) {
        return ApiResponse.success("Offers retrieved",queries.list(new Owner(actor,false),OfferQuery.parse(params,false,false)));
    }

    @GetMapping("/applications/{applicationId}/offers")
    public ApiResponse<Page<Summary>> history(@AuthenticationPrincipal UUID actor, @PathVariable UUID applicationId,
                                              @RequestParam MultiValueMap<String,String> params) {
        return ApiResponse.success("Application offers retrieved",
                queries.applicantHistory(actor,applicationId,OfferQuery.parse(params,false,true)));
    }

    @GetMapping("/offers/{offerId}")
    public ApiResponse<Detail> detail(@AuthenticationPrincipal UUID actor, @PathVariable UUID offerId,
                                      @RequestParam MultiValueMap<String,String> params) {
        OfferQuery.requireEmpty(params);
        return ApiResponse.success("Offer retrieved",queries.detail(new Owner(actor,false),offerId));
    }

    @PatchMapping(path="/offers/{offerId}/accept", consumes="application/json")
    public ApiResponse<Detail> accept(@AuthenticationPrincipal UUID actor, @PathVariable UUID offerId,
            @RequestBody byte[] body, @RequestParam MultiValueMap<String,String> params) {
        OfferQuery.requireEmpty(params);
        return ApiResponse.success("Offer accepted",service.respond(actor,offerId,requests.decision(body),true));
    }

    @PatchMapping(path="/offers/{offerId}/decline", consumes="application/json")
    public ApiResponse<Detail> decline(@AuthenticationPrincipal UUID actor, @PathVariable UUID offerId,
            @RequestBody byte[] body, @RequestParam MultiValueMap<String,String> params) {
        OfferQuery.requireEmpty(params);
        return ApiResponse.success("Offer declined",service.respond(actor,offerId,requests.decision(body),false));
    }
}
