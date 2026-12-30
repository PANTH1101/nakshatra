package com.nakshatra.interview.notification;

import com.nakshatra.interview.entity.InterviewEvent;
import java.util.Optional;
import java.util.UUID;

/** Never queue an entity, email address, joining detail or a security context. */
public record InterviewUpdate(UUID interviewId, long sequence, Recipient recipient) {
    public enum Recipient { APPLICANT, RECRUITER, OTHER_PARTY }

    public static Optional<InterviewUpdate> from(InterviewEvent event) {
        Recipient recipient = switch (event.kind()) {
            case SCHEDULED, RESCHEDULED, RESCHEDULE_DECLINED -> Recipient.APPLICANT;
            case ACCEPTED, DECLINED, RESCHEDULE_REQUESTED -> Recipient.RECRUITER;
            case CANCELLED -> switch (event.actorRole()) {
                case APPLICANT -> Recipient.RECRUITER;
                case RECRUITER -> Recipient.APPLICANT;
                case SYSTEM -> Recipient.OTHER_PARTY;
            };
            case EXPIRED, COMPLETED, NO_SHOW -> null;
        };
        return Optional.ofNullable(recipient)
                .map(role -> new InterviewUpdate(event.id().interviewId(),event.id().sequence(),role));
    }
}
