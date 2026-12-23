package com.nakshatra.resume.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record ResumeMetadata(UUID id, String displayName, boolean preferred, boolean deletionPending,
        Instant createdAt, Instant updatedAt) {
    public record Version(UUID id, int versionNumber, String originalFilename, String contentType,
            long sizeBytes, String sha256, Instant uploadedAt) {}
    public record Detail(ResumeMetadata resume, List<Version> versions) {}
}
