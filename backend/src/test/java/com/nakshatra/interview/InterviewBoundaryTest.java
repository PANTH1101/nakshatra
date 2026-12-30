package com.nakshatra.interview;

import static com.nakshatra.interview.entity.InterviewEvent.ActorRole.*;
import static com.nakshatra.interview.entity.InterviewEvent.Kind.*;
import static org.assertj.core.api.Assertions.*;

import com.nakshatra.common.exception.InvalidRequestException;
import com.nakshatra.interview.entity.Interview;
import com.nakshatra.interview.entity.InterviewMode;
import com.nakshatra.interview.entity.InterviewSlot;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class InterviewBoundaryTest {
    @Test
    void decisionsFreezeAtTheStartAndRecruiterAttendanceOpensExactlyAtEnd() {
        var start = Instant.parse("2028-02-29T10:30:00Z");
        var end = start.plusSeconds(3600);
        var invite = new Interview(UUID.randomUUID(), 1, new InterviewSlot(start,end,"UTC"),
                InterviewMode.PHONE,null,"Call the panel",start.minusSeconds(1800));
        assertThat(invite.actions(APPLICANT,start.minusNanos(1))).containsExactlyInAnyOrder(ACCEPTED,DECLINED,RESCHEDULE_REQUESTED);
        assertThat(invite.actions(APPLICANT,start)).isEmpty();
        assertThat(invite.actions(RECRUITER,start)).isEmpty();
        assertThat(invite.actions(SYSTEM,start)).containsExactly(EXPIRED);
        invite.decide(ACCEPTED,APPLICANT,start.minusSeconds(1),null,null);
        assertThat(invite.actions(APPLICANT,start)).isEmpty();
        assertThat(invite.actions(RECRUITER,end.minusNanos(1))).containsExactly(CANCELLED);
        assertThat(invite.actions(RECRUITER,end)).containsExactlyInAnyOrder(COMPLETED,NO_SHOW);
        assertThat(invite.actions(APPLICANT,end)).isEmpty();
    }

    @Test
    void durationIsElapsedAcrossGapAndInvalidOffsetIsRejected() {
        String zone = "America/New_York";
        var start = OffsetDateTime.parse("2027-03-14T01:45-05:00");
        var slot = InterviewSlot.of(start,zone,45);
        assertThat(slot.endsAt().atZone(java.time.ZoneId.of(zone)).toLocalTime().toString()).isEqualTo("03:30");
        assertThatThrownBy(() -> InterviewSlot.of(start.plusHours(1),zone,45)).isInstanceOf(InvalidRequestException.class);
    }
}
