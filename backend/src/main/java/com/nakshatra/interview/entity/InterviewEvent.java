package com.nakshatra.interview.entity;

import com.nakshatra.common.exception.ConflictException;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.io.Serializable;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.hibernate.annotations.Immutable;

/** The historical schedule contains timing only. Joining instructions stay on the current round. */
@Entity
@Immutable
@Table(schema = "app", name = "interview_events")
public class InterviewEvent {
    @Embeddable
    public record Key(@Column(name = "interview_id") UUID interviewId, long sequence) implements Serializable {
        public Key {
            Objects.requireNonNull(interviewId);
            if (sequence < 0) throw new IllegalArgumentException("Negative interview revision");
        }
    }

    public enum ActorRole { RECRUITER, APPLICANT, SYSTEM }

    public enum Kind {
        SCHEDULED, ACCEPTED, DECLINED, RESCHEDULE_REQUESTED, RESCHEDULE_DECLINED,
        RESCHEDULED, CANCELLED, EXPIRED, COMPLETED, NO_SHOW;

        public boolean recordsSlot() {
            return this == SCHEDULED || this == RESCHEDULED;
        }

        // Event shape only. Ownership, eligibility and current request state require a locked parent.
        private boolean valid(ActorRole actor, InterviewStatus from, InterviewStatus to) {
            if (this == SCHEDULED) {
                return actor == ActorRole.RECRUITER && from == null && to == InterviewStatus.SCHEDULED;
            }
            if (from == null || !from.open()) return false;
            return switch (this) {
                case SCHEDULED -> false;
                case ACCEPTED -> actor == ActorRole.APPLICANT && from == InterviewStatus.SCHEDULED
                        && to == InterviewStatus.ACCEPTED;
                case DECLINED -> actor == ActorRole.APPLICANT && from == InterviewStatus.SCHEDULED
                        && to == InterviewStatus.DECLINED;
                case RESCHEDULE_REQUESTED -> actor == ActorRole.APPLICANT && to == from;
                case RESCHEDULE_DECLINED -> actor == ActorRole.RECRUITER && to == from;
                case RESCHEDULED -> actor == ActorRole.RECRUITER && to == InterviewStatus.SCHEDULED;
                case CANCELLED -> to == InterviewStatus.CANCELLED
                        && (actor != ActorRole.APPLICANT || from == InterviewStatus.ACCEPTED);
                case EXPIRED -> actor == ActorRole.SYSTEM && from == InterviewStatus.SCHEDULED
                        && to == InterviewStatus.EXPIRED;
                case COMPLETED -> actor == ActorRole.RECRUITER && from == InterviewStatus.ACCEPTED
                        && to == InterviewStatus.COMPLETED;
                case NO_SHOW -> actor == ActorRole.RECRUITER && from == InterviewStatus.ACCEPTED
                        && to == InterviewStatus.NO_SHOW;
            };
        }
    }

    @EmbeddedId
    private Key id;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 24)
    private Kind kind;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 12)
    private ActorRole actorRole;
    @Enumerated(EnumType.STRING)
    @Column(length = 16)
    private InterviewStatus fromStatus;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private InterviewStatus toStatus;
    private Instant occurredAt;
    @Embedded
    private InterviewSlot slot;

    protected InterviewEvent() {}

    public InterviewEvent(Key id, Kind kind, ActorRole actorRole, InterviewStatus fromStatus,
                          InterviewStatus toStatus, Instant occurredAt, InterviewSlot slot) {
        this.id = Objects.requireNonNull(id);
        this.kind = Objects.requireNonNull(kind);
        this.actorRole = Objects.requireNonNull(actorRole);
        this.occurredAt = Objects.requireNonNull(occurredAt);
        if ((id.sequence() == 0) != (kind == Kind.SCHEDULED) || kind.recordsSlot() != (slot != null)
                || !kind.valid(actorRole, fromStatus, toStatus)) {
            throw new ConflictException("Invalid interview history event");
        }
        this.fromStatus = fromStatus;
        this.toStatus = toStatus;
        this.slot = slot;
    }

    public static InterviewEvent invitation(Interview interview) {
        return new InterviewEvent(new Key(interview.id(), interview.revision()), Kind.SCHEDULED, ActorRole.RECRUITER,
                null, interview.status(), interview.createdAt(), interview.slot());
    }

    public Key id() { return id; }
    public Kind kind() { return kind; }
    public ActorRole actorRole() { return actorRole; }
    public InterviewStatus fromStatus() { return fromStatus; }
    public InterviewStatus toStatus() { return toStatus; }
    public Instant occurredAt() { return occurredAt; }
    public InterviewSlot slot() { return slot; }
}
