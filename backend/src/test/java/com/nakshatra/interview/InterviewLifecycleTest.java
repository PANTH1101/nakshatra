package com.nakshatra.interview;

import static com.nakshatra.interview.entity.InterviewEvent.ActorRole.*;
import static com.nakshatra.interview.entity.InterviewStatus.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nakshatra.common.exception.ConflictException;
import com.nakshatra.common.exception.InvalidRequestException;
import com.nakshatra.interview.entity.Interview;
import com.nakshatra.interview.entity.InterviewEvent;
import com.nakshatra.interview.entity.InterviewEvent.ActorRole;
import com.nakshatra.interview.entity.InterviewEvent.Kind;
import com.nakshatra.interview.entity.InterviewMode;
import com.nakshatra.interview.entity.InterviewSlot;
import com.nakshatra.interview.entity.InterviewStatus;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class InterviewLifecycleTest {
    private static final Instant START = Instant.parse("2027-02-15T10:30:00Z");
    private static final InterviewSlot SLOT = new InterviewSlot(START, START.plusSeconds(2700), "Asia/Kolkata");
    private static final UUID ID = UUID.randomUUID();

    @Test
    void unansweredInvitationExpiresAtStartWithoutChangingStoredState() {
        var invite = new Interview(ID, 1, SLOT, InterviewMode.PHONE, null, " Call the panel ", START.minusSeconds(3600));
        assertThat(invite.phoneInstructions()).isEqualTo("Call the panel");
        assertThat(invite.effectiveStatus(START.minusNanos(1))).isEqualTo(SCHEDULED);
        assertThat(invite.effectiveStatus(START)).isEqualTo(EXPIRED);
        assertThat(invite.awaitingOutcome(SLOT.endsAt())).isFalse();
        assertThat(invite.status()).isEqualTo(SCHEDULED);
        assertThat(invite.revision()).isZero();
        assertThat(ACCEPTED.effectiveAt(START, SLOT.endsAt())).isEqualTo(ACCEPTED);
        assertThat(InterviewStatus.values()).filteredOn(InterviewStatus::open).containsExactly(SCHEDULED, ACCEPTED);
    }

    private InterviewEvent event(Kind kind, ActorRole actor, InterviewStatus from, InterviewStatus to) {
        return new InterviewEvent(new InterviewEvent.Key(ID, 1), kind, actor, from, to, START,
                kind.recordsSlot() ? SLOT : null);
    }

    @Test
    void proposalAndRefusalPreserveTheAppointmentAndReplacementRequiresFreshAcceptance() {
        for (var state : new InterviewStatus[]{SCHEDULED, ACCEPTED}) {
            assertThat(event(Kind.RESCHEDULE_REQUESTED, APPLICANT, state, state).slot()).isNull();
            assertThat(event(Kind.RESCHEDULE_DECLINED, RECRUITER, state, state).slot()).isNull();
            assertThat(event(Kind.RESCHEDULED, RECRUITER, state, SCHEDULED).slot()).isEqualTo(SLOT);
            assertThat(event(Kind.CANCELLED, SYSTEM, state, CANCELLED).actorRole()).isEqualTo(SYSTEM);
            assertThat(event(Kind.CANCELLED, RECRUITER, state, CANCELLED).slot()).isNull();
        }
        assertThatThrownBy(() -> event(Kind.RESCHEDULED, RECRUITER, ACCEPTED, ACCEPTED))
                .isInstanceOf(ConflictException.class);
        assertThatThrownBy(() -> event(Kind.RESCHEDULED, APPLICANT, ACCEPTED, SCHEDULED))
                .isInstanceOf(ConflictException.class);
    }

    @Test
    void onlyUnansweredInvitationsExpireAndOnlyAcceptedRoundsHaveAttendance() {
        event(Kind.ACCEPTED, APPLICANT, SCHEDULED, ACCEPTED);
        event(Kind.DECLINED, APPLICANT, SCHEDULED, DECLINED);
        event(Kind.CANCELLED, APPLICANT, ACCEPTED, CANCELLED);
        event(Kind.EXPIRED, SYSTEM, SCHEDULED, EXPIRED);
        event(Kind.COMPLETED, RECRUITER, ACCEPTED, COMPLETED);
        event(Kind.NO_SHOW, RECRUITER, ACCEPTED, NO_SHOW);
        assertThatThrownBy(() -> event(Kind.EXPIRED, SYSTEM, ACCEPTED, EXPIRED)).isInstanceOf(ConflictException.class);
        assertThatThrownBy(() -> event(Kind.CANCELLED, APPLICANT, SCHEDULED, CANCELLED)).isInstanceOf(ConflictException.class);
        assertThatThrownBy(() -> event(Kind.NO_SHOW, RECRUITER, SCHEDULED, NO_SHOW)).isInstanceOf(ConflictException.class);
        assertThatThrownBy(() -> event(Kind.COMPLETED, APPLICANT, ACCEPTED, COMPLETED)).isInstanceOf(ConflictException.class);
        for (var state : InterviewStatus.values()) {
            if (!state.open()) {
                assertThatThrownBy(() -> event(Kind.RESCHEDULED, RECRUITER, state, SCHEDULED))
                        .isInstanceOf(ConflictException.class);
            }
        }
    }

    @Test
    void historyRejectsInvalidInitialSequenceAndUnnecessaryOrMissingTiming() {
        assertThatThrownBy(() -> new InterviewEvent.Key(ID, -1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> event(Kind.SCHEDULED, RECRUITER, null, SCHEDULED)).isInstanceOf(ConflictException.class);
        assertThatThrownBy(() -> new InterviewEvent(new InterviewEvent.Key(ID, 0), Kind.ACCEPTED,
                APPLICANT, SCHEDULED, ACCEPTED, START, null)).isInstanceOf(ConflictException.class);
        assertThatThrownBy(() -> new InterviewEvent(new InterviewEvent.Key(ID, 1), Kind.RESCHEDULED,
                RECRUITER, ACCEPTED, SCHEDULED, START, null)).isInstanceOf(ConflictException.class);
        assertThatThrownBy(() -> new InterviewEvent(new InterviewEvent.Key(ID, 1), Kind.RESCHEDULE_REQUESTED,
                APPLICANT, SCHEDULED, SCHEDULED, START, SLOT)).isInstanceOf(ConflictException.class);
    }

    @Test
    void windowIsInclusiveAndTouchingAppointmentsDoNotOverlap() {
        SLOT.validateWindow(START.minusSeconds(1800));
        SLOT.validateWindow(START.minus(90, ChronoUnit.DAYS));
        assertThatThrownBy(() -> SLOT.validateWindow(START.minusSeconds(1799))).isInstanceOf(InvalidRequestException.class);
        assertThatThrownBy(() -> SLOT.validateWindow(START.minus(90, ChronoUnit.DAYS).minusNanos(1)))
                .isInstanceOf(InvalidRequestException.class);
        var next = new InterviewSlot(SLOT.endsAt(), SLOT.endsAt().plusSeconds(900), "UTC");
        var crossing = new InterviewSlot(START.plusSeconds(1800), START.plusSeconds(3600), "UTC");
        assertThat(next.overlaps(SLOT)).isFalse();
        assertThat(SLOT.overlaps(next)).isFalse();
        assertThat(SLOT.overlaps(crossing)).isTrue();
        assertThat(crossing.overlaps(SLOT)).isTrue();
    }

    @Test
    void zoneRulesRejectGapsAndResolveBothFoldsByOffset() {
        var zone = "America/New_York";
        assertThatThrownBy(() -> InterviewSlot.of(OffsetDateTime.parse("2027-03-14T02:30-05:00"), zone, 30))
                .isInstanceOf(InvalidRequestException.class);
        var first = InterviewSlot.of(OffsetDateTime.parse("2027-11-07T01:30-04:00"), zone, 60);
        var second = InterviewSlot.of(OffsetDateTime.parse("2027-11-07T01:30-05:00"), zone, 60);
        assertThat(first.endsAt()).isEqualTo(second.startsAt());
        assertThat(InterviewSlot.of(OffsetDateTime.parse("2027-02-15T16:00+05:30"), "Asia/Kolkata", 45))
                .isEqualTo(SLOT);
        for (var invalid : new String[]{"+05:30", "IST", "Unknown/Zone", "Asia/Kolkata"}) {
            assertThatThrownBy(() -> InterviewSlot.of(OffsetDateTime.parse("2027-02-15T10:30Z"), invalid, 30))
                    .isInstanceOf(InvalidRequestException.class);
        }
    }

    @Test
    void durationAndPrecisionAreExact() {
        var start = OffsetDateTime.parse("2027-02-15T10:30Z");
        assertThat(InterviewSlot.of(start, "UTC", 15).endsAt()).isEqualTo(START.plusSeconds(900));
        assertThat(InterviewSlot.of(start, "UTC", 180).endsAt()).isEqualTo(START.plusSeconds(10800));
        for (int duration : new int[]{-15, 0, 14, 16, 195}) {
            assertThatThrownBy(() -> InterviewSlot.of(start, "UTC", duration)).isInstanceOf(InvalidRequestException.class);
        }
        assertThatThrownBy(() -> InterviewSlot.of(start.plusSeconds(1), "UTC", 30)).isInstanceOf(InvalidRequestException.class);
        assertThatThrownBy(() -> new InterviewSlot(START, SLOT.endsAt().plusNanos(1), "UTC"))
                .isInstanceOf(InvalidRequestException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"http://example.org", "https://user:secret@example.org", "https://localhost",
            "https://127.0.0.1", "https://[::1]", "javascript:alert(1)", "https://example.org/a b", "https://localhost."})
    void rejectsUnsafeLinksWithoutEchoingPrivateDetails(String url) {
        assertThatThrownBy(() -> new Interview(ID, 1, SLOT, InterviewMode.ONLINE, null, url, START.minusSeconds(3600)))
                .isInstanceOf(InvalidRequestException.class).hasMessageNotContaining(url).hasNoCause();
    }

    @Test
    void roundAndChannelFieldsAreBounded() {
        var now = START.minusSeconds(3600);
        assertThatThrownBy(() -> new Interview(ID, 0, SLOT, InterviewMode.PHONE, null, "Call", now))
                .isInstanceOf(InvalidRequestException.class);
        assertThatThrownBy(() -> new Interview(ID, 1, SLOT, InterviewMode.PHONE, "x".repeat(81), "Call", now))
                .isInstanceOf(InvalidRequestException.class);
        for (String value : new String[]{" ", "a\nb", "x".repeat(241)}) {
            assertThatThrownBy(() -> new Interview(ID, 1, SLOT, InterviewMode.IN_PERSON, null, value, now))
                    .isInstanceOf(InvalidRequestException.class);
        }
    }
}
