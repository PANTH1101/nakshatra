package com.nakshatra.interview.entity;

import com.nakshatra.common.exception.InvalidRequestException;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;

@Embeddable
public record InterviewSlot(
        @Column(name = "starts_at") Instant startsAt,
        @Column(name = "ends_at") Instant endsAt,
        @Column(name = "zone_id", length = 64) String zoneId) {

    public InterviewSlot {
        if (zoneId == null || zoneId.length() > 64 || !ZoneId.getAvailableZoneIds().contains(zoneId)
                || (!zoneId.contains("/") && !"UTC".equals(zoneId))) {
            throw new InvalidRequestException("Choose a valid time zone");
        }
        if (startsAt == null || endsAt == null || !startsAt.equals(startsAt.truncatedTo(ChronoUnit.MINUTES))) {
            throw new InvalidRequestException("Choose a start time in whole minutes");
        }
        var duration = Duration.between(startsAt, endsAt);
        long minutes = duration.toMinutes();
        if (minutes < 15 || minutes > 180 || minutes % 15 != 0 || !duration.equals(Duration.ofMinutes(minutes))) {
            throw new InvalidRequestException("Duration must be 15 to 180 minutes in 15-minute steps");
        }
    }

    public static InterviewSlot of(OffsetDateTime start, String zoneId, int minutes) {
        if (start == null || zoneId == null || !ZoneId.getAvailableZoneIds().contains(zoneId)
                || !ZoneId.of(zoneId).getRules().isValidOffset(start.toLocalDateTime(), start.getOffset())) {
            throw new InvalidRequestException("Start time or offset does not match the time zone");
        }
        return new InterviewSlot(start.toInstant(), start.toInstant().plus(minutes, ChronoUnit.MINUTES), zoneId);
    }

    /** Evaluate only for a new offer or proposal, using the caller's database clock. */
    public void validateWindow(Instant now) {
        if (startsAt.isBefore(now.plus(30, ChronoUnit.MINUTES)) || startsAt.isAfter(now.plus(90, ChronoUnit.DAYS))) {
            throw new InvalidRequestException("Choose a time from 30 minutes to 90 days ahead");
        }
    }

    public boolean overlaps(InterviewSlot other) {
        return startsAt.isBefore(other.endsAt) && other.startsAt.isBefore(endsAt);
    }
}
