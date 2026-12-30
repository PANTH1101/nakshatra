package com.nakshatra.interview.entity;

import com.nakshatra.common.exception.InvalidRequestException;
import jakarta.persistence.Column;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.net.URI;
import com.nakshatra.common.exception.ConflictException;
import com.nakshatra.interview.entity.InterviewEvent.ActorRole;
import com.nakshatra.interview.entity.InterviewEvent.Kind;
import java.util.EnumSet;
import java.util.Set;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(schema = "app", name = "interviews")
public class Interview {
    @Id
    private UUID id;
    @Column(name = "application_id", nullable = false, updatable = false)
    private UUID applicationId;
    @Column(name = "round_number", nullable = false, updatable = false)
    private int roundNumber;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private InterviewStatus status;
    @Version
    private long revision;
    @Embedded
    private InterviewSlot slot;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 12)
    private InterviewMode mode;
    @Column(length = 80)
    private String roundLabel;
    @Column(length = 1024)
    private String meetingUrl;
    @Column(length = 240)
    private String venue;
    @Column(length = 240)
    private String phoneInstructions;
    private Instant proposedStart;
    @Column(length = 64)
    private String proposedZone;
    @Column(updatable = false, nullable = false)
    private Instant createdAt;
    private Instant updatedAt;
    private Instant finishedAt;

    protected Interview() {}

    /** One channel-specific value; never include it in an event or log message. */
    public Interview(UUID applicationId, int roundNumber, InterviewSlot slot, InterviewMode mode,
                     String roundLabel, String joiningDetails, Instant now) {
        if (roundNumber < 1) throw new InvalidRequestException("Invalid round number");
        this.id = UUID.randomUUID();
        this.applicationId = Objects.requireNonNull(applicationId);
        this.roundNumber = roundNumber;
        this.status = InterviewStatus.SCHEDULED;
        this.slot = Objects.requireNonNull(slot);
        this.mode = Objects.requireNonNull(mode);
        this.roundLabel = roundLabel == null ? null : text(roundLabel, 80);
        switch (mode) {
            case ONLINE -> meetingUrl = meetingLink(text(joiningDetails, 1024));
            case IN_PERSON -> venue = text(joiningDetails, 240);
            case PHONE -> phoneInstructions = text(joiningDetails, 240);
        }
        this.createdAt = this.updatedAt = Objects.requireNonNull(now);
    }

    private static String text(String value, int limit) {
        if (value == null || value.isBlank() || value.codePoints().anyMatch(Character::isISOControl)) {
            throw new InvalidRequestException("Invalid interview details");
        }
        var trimmed = value.strip();
        if (trimmed.codePointCount(0, trimmed.length()) > limit) {
            throw new InvalidRequestException("Interview details are too long");
        }
        return trimmed;
    }

    private static String meetingLink(String value) {
        try {
            var uri = URI.create(value);
            var host = uri.getHost();
            if ("https".equalsIgnoreCase(uri.getScheme()) && host != null && uri.getRawUserInfo() == null
                    && host.contains(".") && !host.endsWith(".") && !host.toLowerCase(java.util.Locale.ROOT).endsWith(".localhost")
                    && uri.getPort() != 0 && uri.getPort() <= 65535 && !host.matches("[0-9.]+") && !host.startsWith("[")) {
                return value;
            }
        } catch (IllegalArgumentException ignored) {
            // URI errors may contain the private meeting link.
        }
        throw new InvalidRequestException("Use a private HTTPS meeting link");
    }

    public UUID id() { return id; }
    public UUID applicationId() { return applicationId; }
    public int roundNumber() { return roundNumber; }
    public InterviewStatus status() { return status; }
    public long revision() { return revision; }
    public InterviewSlot slot() { return slot; }
    public InterviewMode mode() { return mode; }
    public String roundLabel() { return roundLabel; }
    public String meetingUrl() { return meetingUrl; }
    public String venue() { return venue; }
    public String phoneInstructions() { return phoneInstructions; }
    public Instant proposedStart() { return proposedStart; }
    public String proposedZone() { return proposedZone; }
    public Instant createdAt() { return createdAt; }
    public Instant updatedAt() { return updatedAt; }
    public Instant finishedAt() { return finishedAt; }

    public InterviewStatus effectiveStatus(Instant asOf) {
        return status.effectiveAt(slot.startsAt(), asOf);
    }

    public boolean awaitingOutcome(Instant asOf) {
        return status == InterviewStatus.ACCEPTED && !asOf.isBefore(slot.endsAt());
    }

    /** Same decision boundary drives both the command guard and the role's allowed actions. */
    public Set<Kind> actions(ActorRole actor, Instant now) {
        var allowed = EnumSet.noneOf(Kind.class);
        if (!status.open()) return allowed;
        boolean before = now.isBefore(slot.startsAt());
        if (actor == ActorRole.SYSTEM) {
            allowed.add(effectiveStatus(now) == InterviewStatus.EXPIRED ? Kind.EXPIRED : Kind.CANCELLED);
        } else if (actor == ActorRole.APPLICANT && before) {
            if (status == InterviewStatus.SCHEDULED) {
                allowed.add(Kind.ACCEPTED);
                allowed.add(Kind.DECLINED);
            } else {
                allowed.add(Kind.CANCELLED);
            }
            if (proposedStart == null) allowed.add(Kind.RESCHEDULE_REQUESTED);
        } else if (actor == ActorRole.RECRUITER) {
            if (before) {
                allowed.add(Kind.RESCHEDULED);
                if (proposedStart != null) allowed.add(Kind.RESCHEDULE_DECLINED);
            }
            if (awaitingOutcome(now)) {
                allowed.add(Kind.COMPLETED);
                allowed.add(Kind.NO_SHOW);
            } else if (effectiveStatus(now).open()) {
                allowed.add(Kind.CANCELLED);
            }
        }
        return allowed;
    }

    public InterviewEvent decide(Kind kind, ActorRole actor, Instant now, Interview replacement, InterviewSlot proposal) {
        if (!actions(actor, now).contains(kind)) throw new ConflictException("Interview decision unavailable");
        var previous = status;
        proposedStart = null;
        proposedZone = null;
        switch (kind) {
            case RESCHEDULE_REQUESTED -> {
                proposedStart = proposal.startsAt();
                proposedZone = proposal.zoneId();
            }
            case RESCHEDULE_DECLINED -> { /* Keep the original reservation. */ }
            case RESCHEDULED -> {
                if (slot.equals(replacement.slot) && mode == replacement.mode
                        && Objects.equals(meetingUrl, replacement.meetingUrl)
                        && Objects.equals(venue, replacement.venue)
                        && Objects.equals(phoneInstructions, replacement.phoneInstructions)) {
                    throw new InvalidRequestException("Choose a different appointment");
                }
                slot = replacement.slot;
                mode = replacement.mode;
                roundLabel = replacement.roundLabel;
                meetingUrl = replacement.meetingUrl;
                venue = replacement.venue;
                phoneInstructions = replacement.phoneInstructions;
                status = InterviewStatus.SCHEDULED;
            }
            case SCHEDULED -> throw new IllegalStateException("Invitation already exists");
            default -> status = InterviewStatus.valueOf(kind.name());
        }
        updatedAt = kind == Kind.EXPIRED ? slot.startsAt() : now;
        if (!status.open()) {
            finishedAt = updatedAt;
            meetingUrl = null;
            venue = null;
            phoneInstructions = null;
        }
        // Hibernate increments @Version on flush. History and round share this transaction.
        return new InterviewEvent(new InterviewEvent.Key(id, revision + 1), kind, actor, previous, status,
                updatedAt, kind.recordsSlot() ? slot : null);
    }
}
