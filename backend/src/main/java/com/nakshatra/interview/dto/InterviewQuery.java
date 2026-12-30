package com.nakshatra.interview.dto;

import com.nakshatra.common.exception.InvalidRequestException;
import com.nakshatra.interview.entity.InterviewStatus;
import com.nakshatra.job.dto.JobQuery.Pagination;
import java.util.Set;
import java.util.UUID;
import org.springframework.util.MultiValueMap;

public record InterviewQuery(View view, InterviewStatus status, UUID jobId, Pagination pagination) {
    public enum View { UPCOMING, PAST, ALL }

    public static InterviewQuery parse(MultiValueMap<String,String> params, boolean recruiter, boolean nested) {
        Set<String> keys = nested ? Set.of("page","size") : recruiter
                ? Set.of("page","size","status","view","jobId") : Set.of("page","size","status","view");
        params.forEach((key, values) -> {
            if (!keys.contains(key) || values.size()!=1 || values.getFirst().isBlank()) throw invalid();
        });
        try {
            var view = params.containsKey("view") ? View.valueOf(params.getFirst("view")) : nested ? View.ALL : View.UPCOMING;
            var status = params.containsKey("status") ? InterviewStatus.valueOf(params.getFirst("status")) : null;
            var job = params.containsKey("jobId") ? UUID.fromString(params.getFirst("jobId")) : null;
            if (job != null && !job.toString().equalsIgnoreCase(params.getFirst("jobId"))) throw invalid();
            return new InterviewQuery(view,status,job,Pagination.from(params));
        } catch (IllegalArgumentException malformed) {
            throw invalid();
        }
    }

    public static void requireEmpty(MultiValueMap<String, String> params) {
        if (!params.isEmpty()) throw invalid();
    }

    private static InvalidRequestException invalid() {
        return new InvalidRequestException("Invalid interview filters");
    }
}
