package com.nakshatra.offer.entity;

import java.time.Instant;
import java.util.UUID;

public record Offer(UUID id, UUID applicationId, OfferStatus status, long revision, Instant issuedAt,
                    Instant expiresAt, Instant resolvedAt, Reason reason, OfferTerms terms) {
    public enum Reason { RECRUITER, REPLACED, APPLICATION_ENDED, LISTING_CLOSED }

    public OfferStatus effectiveAt(Instant now) {
        return status == OfferStatus.PENDING && !now.isBefore(expiresAt) ? OfferStatus.EXPIRED : status;
    }
}
