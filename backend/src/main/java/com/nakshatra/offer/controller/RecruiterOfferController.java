package com.nakshatra.offer.controller;

import com.nakshatra.application.service.InterviewAccess.Owner;
import com.nakshatra.common.response.ApiResponse;
import com.nakshatra.job.dto.JobResponse.Page;
import com.nakshatra.offer.dto.OfferQuery;
import com.nakshatra.offer.dto.OfferRequest;
import com.nakshatra.offer.dto.OfferResponse.*;
import com.nakshatra.offer.service.OfferQueries;
import com.nakshatra.offer.service.OfferService;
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
public class RecruiterOfferController {
    private static final String NESTED = "/jobs/{jobId}/applications/{applicationId}/offers";
    private final OfferQueries queries;
    private final OfferService service;
    private final OfferRequest requests;

    public RecruiterOfferController(OfferQueries queries, OfferService service, OfferRequest requests) {
        this.queries = queries;
        this.service = service;
        this.requests = requests;
    }

    @GetMapping("/offers")
    public ApiResponse<Page<Summary>> list(@AuthenticationPrincipal UUID actor,
                                           @RequestParam MultiValueMap<String,String> params) {
        return ApiResponse.success("Offers retrieved",queries.list(new Owner(actor,true),OfferQuery.parse(params,true,false)));
    }

    @GetMapping("/offers/{offerId}")
    public ApiResponse<Detail> detail(@AuthenticationPrincipal UUID actor, @PathVariable UUID offerId,
                                      @RequestParam MultiValueMap<String,String> params) {
        OfferQuery.requireEmpty(params);
        return ApiResponse.success("Offer retrieved",queries.detail(new Owner(actor,true),offerId));
    }

    @GetMapping(NESTED)
    public ApiResponse<Eligibility> history(@AuthenticationPrincipal UUID actor, @PathVariable UUID jobId,
            @PathVariable UUID applicationId, @RequestParam MultiValueMap<String,String> params) {
        return ApiResponse.success("Application offers retrieved",
                queries.eligibility(new Owner(actor,true),jobId,applicationId,OfferQuery.parse(params,true,true)));
    }

    @PostMapping(path=NESTED, consumes="application/json")
    public ResponseEntity<ApiResponse<Detail>> issue(@AuthenticationPrincipal UUID actor, @PathVariable UUID jobId,
            @PathVariable UUID applicationId, @RequestBody byte[] body, @RequestParam MultiValueMap<String,String> params) {
        OfferQuery.requireEmpty(params);
        var result = service.issue(actor,jobId,applicationId,requests.issue(body));
        return ResponseEntity.created(URI.create("/api/v1/recruiter/offers/" + result.summary().id()))
                .body(ApiResponse.success("Offer issued",result));
    }

    @PatchMapping(path="/offers/{offerId}/withdraw", consumes="application/json")
    public ApiResponse<Detail> withdraw(@AuthenticationPrincipal UUID actor, @PathVariable UUID offerId,
            @RequestBody byte[] body, @RequestParam MultiValueMap<String,String> params) {
        OfferQuery.requireEmpty(params);
        return ApiResponse.success("Offer withdrawn",service.withdraw(actor,offerId,requests.decision(body)));
    }

    @PatchMapping(path="/offers/{offerId}/replace", consumes="application/json")
    public ApiResponse<Detail> replace(@AuthenticationPrincipal UUID actor, @PathVariable UUID offerId,
            @RequestBody byte[] body, @RequestParam MultiValueMap<String,String> params) {
        OfferQuery.requireEmpty(params);
        return ApiResponse.success("Offer replaced",service.replace(actor,offerId,requests.replacement(body)));
    }
}
