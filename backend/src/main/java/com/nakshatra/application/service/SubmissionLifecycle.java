package com.nakshatra.application.service;

import java.util.List;
import java.util.UUID;

/** Delivered synchronously inside the caller's transaction, with parent rows already locked. */
public final class SubmissionLifecycle {
    private SubmissionLifecycle() {}

    public record Terminated(UUID applicationId) {}
    public record ListingClosed(UUID jobId) {}
    public record Purge(List<UUID> applications) {}
}
