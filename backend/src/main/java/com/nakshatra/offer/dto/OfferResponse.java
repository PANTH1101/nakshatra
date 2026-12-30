package com.nakshatra.offer.dto;

import com.nakshatra.application.entity.ApplicationStatus;
import com.nakshatra.job.dto.JobResponse.Page;
import com.nakshatra.offer.entity.Offer.Reason;
import com.nakshatra.offer.entity.OfferStatus;
import com.nakshatra.offer.entity.OfferTerms;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class OfferResponse {
    private OfferResponse() {}

    public record Summary(UUID id, UUID applicationId, UUID jobId, String title, String company,
                          OfferStatus status, long revision, Instant issuedAt, Instant expiresAt) {}

    public record Detail(Summary summary, OfferTerms terms, Instant resolvedAt, Reason reason,
                         ApplicationStatus applicationStatus, long applicationRevision, List<String> allowedActions) {}

    public record Eligibility(Page<Summary> offers, boolean canIssue, String reason, long applicationRevision,
                              Instant defaultDeadline, Instant latestDeadline) {}
}
