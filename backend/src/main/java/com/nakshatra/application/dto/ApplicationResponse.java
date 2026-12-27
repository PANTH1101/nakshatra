package com.nakshatra.application.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import com.nakshatra.application.entity.ApplicationStatus;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class ApplicationResponse {
    private ApplicationResponse() {}

    public record Summary(UUID id, UUID jobId, ApplicationStatus status, long revision, Instant submittedAt,
                          String title, String companyDisplayName, String fullName) {}

    public record Event(long sequence, String actorRole, ApplicationStatus fromStatus,
                        ApplicationStatus toStatus, Instant occurredAt) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Attachment(String state, String originalFilename, Integer versionNumber,
                             String contentType, Long sizeBytes) {}

    public record Detail(UUID id, UUID jobId, ApplicationStatus status, long revision,
                         Instant submittedAt, Instant updatedAt, int snapshotSchemaVersion,
                         JsonNode jobSnapshot, JsonNode applicantSnapshot, List<Event> history,
                         Attachment attachment) {}
}
