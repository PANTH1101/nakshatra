package com.nakshatra.resume.parsing.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
import java.util.UUID;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record ResumeParseJob(UUID id, UUID resumeVersionId, ResumeParseStatus status, int attemptCount,
        Instant createdAt, Instant updatedAt, Instant expiresAt, int schemaVersion, Long profileRevision,
        ResumeCandidateDraft candidateDraft, ResumeParseFailure failureCode) {}
