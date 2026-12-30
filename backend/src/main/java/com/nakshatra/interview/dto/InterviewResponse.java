package com.nakshatra.interview.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.nakshatra.interview.entity.InterviewEvent;
import com.nakshatra.interview.entity.InterviewEvent.ActorRole;
import com.nakshatra.interview.entity.InterviewEvent.Kind;
import com.nakshatra.interview.entity.InterviewMode;
import com.nakshatra.interview.entity.InterviewSlot;
import com.nakshatra.interview.entity.InterviewStatus;
import com.nakshatra.job.dto.JobResponse.Page;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

public final class InterviewResponse {
    private InterviewResponse() {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Summary(UUID id, UUID applicationId, UUID jobId, String title, String companyDisplayName,
                          String fullName, int roundNumber, String roundLabel, InterviewStatus status,
                          long revision, Instant startsAt, Instant endsAt, String zoneId, InterviewMode mode,
                          boolean requestPending, boolean awaitingOutcome) {}

    public record Scheduling(@JsonUnwrapped Page<Summary> rounds, boolean canSchedule, long applicationRevision,
                             String reason, UUID activeInterviewId) {}

    public record Event(long sequence, Kind kind, ActorRole actorRole, InterviewStatus fromStatus,
                        InterviewStatus toStatus, Instant occurredAt, InterviewSlot slot) {
        public static Event from(InterviewEvent e) {
            return new Event(e.id().sequence(),e.kind(),e.actorRole(),e.fromStatus(),e.toStatus(),e.occurredAt(),e.slot());
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Detail(@JsonUnwrapped Summary summary, Instant createdAt, Instant updatedAt,
                         InterviewSlot proposal, Set<Kind> allowedActions, List<Event> events,
                         String location, String venue, String meetingUrl, String phoneInstructions) {
        @Override public String toString() { return "Private interview detail"; }
    }
}
