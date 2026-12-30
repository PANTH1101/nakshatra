package com.nakshatra.offer.dto;

import com.nakshatra.common.exception.InvalidRequestException;
import com.nakshatra.job.dto.JobQuery.Pagination;
import com.nakshatra.offer.entity.OfferStatus;
import java.util.Set;
import java.util.UUID;
import org.springframework.util.MultiValueMap;

public record OfferQuery(Pagination pagination, OfferStatus status, UUID jobId) {
    public static OfferQuery parse(MultiValueMap<String,String> params, boolean recruiter, boolean nested) {
        Set<String> keys = nested ? Set.of("page","size") : recruiter
                ? Set.of("page","size","status","jobId") : Set.of("page","size","status");
        params.forEach((key, values) -> {
            if (!keys.contains(key) || values.size() != 1 || values.getFirst().isBlank()) throw invalid();
        });
        try {
            String job = params.getFirst("jobId");
            UUID id = job == null ? null : UUID.fromString(job);
            if (id != null && !id.toString().equalsIgnoreCase(job)) throw invalid();
            String status = params.getFirst("status");
            return new OfferQuery(Pagination.from(params),status == null ? null : OfferStatus.valueOf(status),id);
        } catch (IllegalArgumentException malformed) {
            throw invalid();
        }
    }

    public static void requireEmpty(MultiValueMap<String,String> params) {
        if (!params.isEmpty()) throw invalid();
    }

    private static InvalidRequestException invalid() {
        return new InvalidRequestException("Invalid offer filters");
    }
}
