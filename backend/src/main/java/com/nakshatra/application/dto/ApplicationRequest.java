package com.nakshatra.application.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import java.io.IOException;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.nakshatra.application.entity.ApplicationStatus;
import com.nakshatra.common.exception.InvalidRequestException;
import com.nakshatra.job.dto.JobJson;
import com.nakshatra.job.dto.JobQuery;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.util.Set;
import java.util.UUID;
import org.springframework.util.MultiValueMap;

public sealed interface ApplicationRequest {
    @JsonAnySetter
    default void rejectUnknownField(String name, Object value) {
        throw new IllegalArgumentException("Unsupported application field");
    }

    record Submit(@NotNull UUID resumeId, @NotNull UUID resumeVersionId) implements ApplicationRequest {}

    // Jackson otherwise accepts enum ordinals, accidentally turning a number into a hiring decision.
    final class StatusValue extends JsonDeserializer<ApplicationStatus> {
        @Override
        public ApplicationStatus deserialize(JsonParser parser, DeserializationContext context) throws IOException {
            if (parser.hasToken(JsonToken.VALUE_STRING)) {
                try {
                    return ApplicationStatus.valueOf(parser.getText());
                } catch (IllegalArgumentException invalid) {
                    // Report one safe validation error for invalid names and types.
                }
            }
            throw context.weirdStringException("", ApplicationStatus.class, "Unsupported application status");
        }
    }

    record Review(@NotNull @JsonDeserialize(using = StatusValue.class) ApplicationStatus status,
                  @NotNull @Min(0) @JsonDeserialize(using = JobJson.RevisionValue.class) Long expectedRevision)
            implements ApplicationRequest {}

    record Query(JobQuery.Pagination pagination, ApplicationStatus status) {
        public static Query parse(MultiValueMap<String, String> params, boolean recruiter) {
            var allowed = recruiter ? Set.of("status", "page", "size") : Set.of("page", "size");
            params.forEach((key, values) -> {
                if (!allowed.contains(key) || values.size() != 1) {
                    throw new InvalidRequestException("Unknown or repeated application query parameter");
                }
            });
            try {
                return new Query(JobQuery.Pagination.from(params),
                        params.containsKey("status") ? ApplicationStatus.valueOf(params.getFirst("status")) : null);
            } catch (IllegalArgumentException invalid) {
                throw new InvalidRequestException("Unsupported status filter");
            }
        }
    }
}
