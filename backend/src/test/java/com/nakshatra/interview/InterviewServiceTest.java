package com.nakshatra.interview;

import static com.nakshatra.interview.entity.InterviewEvent.Kind.*;
import static org.assertj.core.api.Assertions.*;

import com.nakshatra.application.retention.ApplicationPrivacyService;
import com.nakshatra.application.retention.ApplicationPrivacyService.Approval;
import com.nakshatra.application.retention.ApplicationRetention;
import com.nakshatra.application.retention.ErasureRegister;
import com.nakshatra.application.service.ApplicationService;
import com.nakshatra.application.service.InterviewAccess;
import com.nakshatra.common.exception.ConflictException;
import com.nakshatra.common.exception.InvalidRequestException;
import com.nakshatra.common.exception.ResourceNotFoundException;
import com.nakshatra.interview.entity.InterviewEvent.Kind;
import com.nakshatra.job.service.RecruiterJobService;
import com.nakshatra.application.entity.ApplicationStatus;
import com.nakshatra.application.repository.ApplicationRepository.Scope;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;

class InterviewServiceTest extends InterviewDatabase {
    @Autowired ApplicationService applications;
    @Autowired RecruiterJobService jobs;
    @Autowired InterviewAccess access;
    @Autowired ApplicationPrivacyService privacy;
    @Autowired ErasureRegister register;
    @Autowired ApplicationRetention retention;

    @Test
    void replacementResetsConsentWithExactlyOneEventPerRevision() {
        var p = pair();
        var id = schedule(p, 0);
        service.change(p.candidate(), id, 0, ACCEPTED, null, null, null);
        service.change(p.candidate(), id, 1, RESCHEDULE_REQUESTED, null, start.plusHours(1), "UTC");
        assertThat(status(id)).isEqualTo("ACCEPTED");
        assertThatThrownBy(() -> service.change(p.candidate(), id, 2, RESCHEDULE_REQUESTED,
                null, start.plusHours(2), "UTC")).isInstanceOf(ConflictException.class);
        service.change(p.manager(), id, 2, RESCHEDULE_DECLINED, null, null, null);
        service.change(p.manager(), id, 3, RESCHEDULED, offer(60), null, null);
        assertThat(status(id)).isEqualTo("SCHEDULED");
        assertThatThrownBy(() -> service.change(p.candidate(), id, 3, ACCEPTED, null, null, null))
                .isInstanceOf(ConflictException.class);
        service.change(p.candidate(), id, 4, ACCEPTED, null, null, null);
        service.change(p.candidate(), id, 5, CANCELLED, null, null, null);
        assertThat(db.queryForList("""
                SELECT kind FROM app.interview_events WHERE interview_id=? ORDER BY sequence
                """, String.class, id)).containsExactly("SCHEDULED","ACCEPTED","RESCHEDULE_REQUESTED",
                        "RESCHEDULE_DECLINED","RESCHEDULED","ACCEPTED","CANCELLED");
        assertThat(db.queryForObject("SELECT meeting_url FROM app.interviews WHERE id=?", String.class, id)).isNull();
        var next = schedule(p, 60);
        assertThat(db.queryForObject("SELECT round_number FROM app.interviews WHERE id=?", Integer.class, next)).isEqualTo(2);
        service.change(p.candidate(), next, 0, DECLINED, null, null, null);
        assertThat(status(next)).isEqualTo("DECLINED");
    }

    @Test
    void requiresMatchingParentRevisionShortlistAndCutoff() {
        var p = pair();
        assertThatThrownBy(() -> service.schedule(p.recruiter(), UUID.randomUUID(), p.application(), 2, offer(0)))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.schedule(p.recruiter(), p.job(), p.application(), 1, offer(0)))
                .isInstanceOf(ConflictException.class);
        assertThatThrownBy(() -> schedule(p, -4320)).isInstanceOf(InvalidRequestException.class);
        db.update("UPDATE app.job_applications SET status='UNDER_REVIEW' WHERE id=?", p.application());
        assertThatThrownBy(() -> schedule(p, 0)).isInstanceOf(ConflictException.class);
        db.update("UPDATE app.job_applications SET status='SHORTLISTED' WHERE id=?", p.application());
        db.update("UPDATE app.job_application_attachments SET purge_after=now()+interval '1 day' WHERE application_id=?", p.application());
        assertThatThrownBy(() -> schedule(p, 0)).isInstanceOf(ConflictException.class);
        var id = schedule(p, -3600);
        assertThatThrownBy(() -> service.change(p.manager(), id, 0, ACCEPTED, null, null, null))
                .isInstanceOf(ConflictException.class);
        assertThatThrownBy(() -> service.change(p.candidate(), id, 0, COMPLETED, null, null, null))
                .isInstanceOf(ConflictException.class);
        assertThatThrownBy(() -> service.change(p.candidate(), id, 0, RESCHEDULE_REQUESTED,
                null, start, "UTC")).isInstanceOf(ConflictException.class);
    }

    @Test
    void replacementChecksCalendarsButIgnoresNonBindingProposalsAndTouchingSlots() {
        var p = pair();
        var id = schedule(p, 0);
        service.change(p.candidate(), id, 0, RESCHEDULE_REQUESTED, null, start.plusMinutes(45), "UTC");
        var other = pair(account("RECRUITER"), p.applicant());
        schedule(other, 45);
        assertThatThrownBy(() -> service.change(p.manager(), id, 1, RESCHEDULED, offer(45), null, null))
                .isInstanceOf(ConflictException.class);
        assertThat(status(id)).isEqualTo("SCHEDULED");
        service.change(p.manager(), id, 1, RESCHEDULED, offer(120), null, null);
    }

    private void past(UUID id) {
        db.update("""
                UPDATE app.interviews SET starts_at=date_trunc('minute',now())-interval '2 hours',
                ends_at=date_trunc('minute',now())-interval '75 minutes',created_at=now()-interval '3 hours',
                updated_at=now()-interval '3 hours' WHERE id=?
                """, id);
    }

    @Test
    void overdueInvitationExpiresOnlyOnSuccessfulNewRound() {
        var p = pair();
        var id = schedule(p, 0);
        past(id);
        assertThatThrownBy(() -> service.change(p.candidate(), id, 0, ACCEPTED, null, null, null))
                .isInstanceOf(ConflictException.class);
        assertThatThrownBy(() -> schedule(p, -4320)).isInstanceOf(InvalidRequestException.class);
        assertThat(status(id)).isEqualTo("SCHEDULED");
        schedule(p, 0);
        assertThat(status(id)).isEqualTo("EXPIRED");
        assertThat(db.queryForObject("""
                SELECT e.occurred_at=i.starts_at FROM app.interview_events e JOIN app.interviews i ON i.id=e.interview_id
                WHERE i.id=? AND e.kind='EXPIRED'
                """, Boolean.class, id)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings={"COMPLETED","NO_SHOW"})
    void recruiterAloneMaySetAttendanceAfterEnd(String kind) {
        var p = pair();
        var id = schedule(p, 0);
        service.change(p.candidate(), id, 0, ACCEPTED, null, null, null);
        assertThatThrownBy(() -> service.change(p.manager(), id, 1, Kind.valueOf(kind), null, null, null))
                .isInstanceOf(ConflictException.class);
        past(id);
        assertThatThrownBy(() -> schedule(p, 0)).isInstanceOf(ConflictException.class);
        service.change(p.manager(), id, 1, Kind.valueOf(kind), null, null, null);
        assertThat(status(id)).isEqualTo(kind);
    }

    @Test
    void closureKeepsCompatibleSlotsAndCancelsOnlyMeetingsBeyondCutoff() {
        var p = pair();
        var id = schedule(p, 0);
        jobs.close(p.recruiter(), p.job(), 0);
        assertThat(status(id)).isEqualTo("SCHEDULED");
        service.change(p.manager(), id, 0, CANCELLED, null, null, null);
        assertThat(status(schedule(p, 10))).isEqualTo("SCHEDULED");
        var early = shortRetention();
        var later = schedule(early, 0);
        jobs.close(early.recruiter(), early.job(), 0);
        assertThat(status(later)).isEqualTo("CANCELLED");
    }

    @Test
    void cutoffDeniesImmediatelyAndCleanupDropsRoundsAndEventsBeforeHistory() {
        var p = pair();
        var id = schedule(p, 0);
        db.update("UPDATE app.job_application_attachments SET purge_after=now()-interval '1 minute' WHERE application_id=?", p.application());
        assertThatThrownBy(() -> access.resolve(p.candidate(), p.application(), null))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.change(p.candidate(), id, 0, ACCEPTED, null, null, null))
                .isInstanceOf(ResourceNotFoundException.class);
        db.update("UPDATE app.job_application_attachments SET retry_at=now()+interval '1 day' WHERE application_id=?", p.application());
        retention.processBatch();
        assertPurged(p, id);
    }

    void assertPurged(Pair p, UUID id) {
        assertThat(db.queryForObject("SELECT count(*) FROM app.interviews WHERE id=?", Integer.class, id)).isZero();
        assertThat(db.queryForObject("SELECT count(*) FROM app.interview_events WHERE interview_id=?", Integer.class, id)).isZero();
        assertThat(db.queryForObject("SELECT count(*) FROM app.job_applications WHERE id=?", Integer.class, p.application())).isOne();
    }

    @ParameterizedTest
    @ValueSource(booleans={true,false})
    void authorizedErasureRemovesBothSidesBeforeUnlinkAndIsIdempotent(boolean employer) {
        var p = pair();
        var id = schedule(p, 0);
        var subject = employer ? p.recruiter() : p.applicant();
        var approval = new Approval(UUID.randomUUID(), ApplicationPrivacyService.Scope.ACCOUNT_DELETION,
                UUID.randomUUID(), UUID.randomUUID());
        var instruction = register.register(subject, approval);
        privacy.revoke(subject, instruction);
        privacy.revoke(subject, instruction);
        assertPurged(p, id);
        assertThat(privacy.verifyCompletion(subject, instruction).linksSevered()).isTrue();
    }

    @Test
    void parentRollbackAlsoRollsBackTheChildAndItsHistory() {
        var p = pair();
        var id = schedule(p, 0);
        tx.executeWithoutResult(transaction -> {
            applications.transition(new Scope(p.applicant(), null), p.application(), 2, ApplicationStatus.WITHDRAWN);
            assertThat(status(id)).isEqualTo("CANCELLED");
            transaction.setRollbackOnly();
        });
        assertThat(status(id)).isEqualTo("SCHEDULED");
        assertThat(db.queryForObject("SELECT count(*) FROM app.interview_events WHERE interview_id=?", Integer.class, id))
                .isOne();
    }
}
