package com.nakshatra.interview;

import static com.nakshatra.interview.entity.InterviewEvent.Kind.*;
import static org.assertj.core.api.Assertions.assertThat;

import com.nakshatra.application.entity.ApplicationStatus;
import com.nakshatra.application.repository.ApplicationRepository.Scope;
import com.nakshatra.application.retention.ApplicationPrivacyService;
import com.nakshatra.application.retention.ErasureRegister;
import com.nakshatra.application.service.ApplicationService;
import com.nakshatra.common.exception.ConflictException;
import com.nakshatra.common.exception.ResourceNotFoundException;
import com.nakshatra.job.service.RecruiterJobService;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;

class InterviewRaceTest extends InterviewDatabase {
    @Autowired com.nakshatra.application.retention.ApplicationRetention retention;
    @Autowired ApplicationService applications;
    @Autowired RecruiterJobService jobs;
    @Autowired ApplicationPrivacyService privacy;
    @Autowired ErasureRegister register;

    // Two distinct PostgreSQL sessions. Only an explicit losing business decision counts as contention.
    private int race(Runnable left, Runnable right) throws Exception {
        var ready = new CyclicBarrier(2);
        try (var threads = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var futures = java.util.stream.Stream.of(left, right).map(work -> threads.submit(() -> {
                ready.await(5, TimeUnit.SECONDS);
                try {
                    work.run();
                    return 1;
                } catch (ConflictException | ResourceNotFoundException lost) {
                    return 0;
                }
            })).toList();
            return futures.getFirst().get(12, TimeUnit.SECONDS) + futures.getLast().get(12, TimeUnit.SECONDS);
        }
    }

    @ParameterizedTest
    @ValueSource(strings={"same","applicant","recruiter"})
    void parentAndCalendarRacesCommitOnlyOneRound(String axis) throws Exception {
        var p = pair();
        var q = switch (axis) {
            case "same" -> p;
            case "applicant" -> pair(account("RECRUITER"), p.applicant());
            default -> pair(p.recruiter(), account("APPLICANT"));
        };
        assertThat(race(() -> schedule(p, 0), () -> schedule(q, 15))).isOne();
        assertThat(db.queryForObject("""
                SELECT count(*) FROM app.interviews WHERE application_id IN (?,?)
                """, Integer.class, p.application(), q.application())).isOne();
    }

    @Test
    void acceptingAndReplacingOneRevisionCannotBothSucceed() throws Exception {
        var p = pair();
        var id = schedule(p, 0);
        assertThat(race(() -> service.change(p.candidate(), id, 0, ACCEPTED, null, null, null),
                () -> service.change(p.manager(), id, 0, RESCHEDULED, offer(60), null, null))).isOne();
        assertThat(db.queryForObject("SELECT count(*) FROM app.interview_events WHERE interview_id=?", Integer.class, id))
                .isEqualTo(2);
        assertThat(db.queryForObject("""
                SELECT e.to_status=i.status FROM app.interviews i JOIN app.interview_events e
                ON e.interview_id=i.id AND e.sequence=i.revision WHERE i.id=? AND i.revision=1
                """, Boolean.class, id)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(booleans={true,false})
    void parentTerminationWinsOverAcceptance(boolean withdraw) throws Exception {
        var p = pair();
        var id = schedule(p, 0);
        var scope = withdraw ? new Scope(p.applicant(), null) : new Scope(p.recruiter(), p.job());
        var target = withdraw ? ApplicationStatus.WITHDRAWN : ApplicationStatus.REJECTED;
        race(() -> applications.transition(scope, p.application(), 2, target),
                () -> service.change(p.candidate(), id, 0, ACCEPTED, null, null, null));
        assertThat(status(id)).isEqualTo("CANCELLED");
        assertThat(db.queryForObject("SELECT status FROM app.job_applications WHERE id=?", String.class,
                p.application())).isEqualTo(target.name());
        assertThat(db.queryForObject("""
                SELECT count(*) FROM app.interview_events WHERE interview_id=? AND kind='CANCELLED' AND actor_role='SYSTEM'
                """, Integer.class, id)).isOne();
    }

    @Test
    void closureAndReplacementCannotLeaveAnIncompatibleSlot() throws Exception {
        var p = shortRetention();
        var id = schedule(p, -3600);
        race(() -> jobs.close(p.recruiter(), p.job(), 0),
                () -> service.change(p.manager(), id, 0, RESCHEDULED, offer(0), null, null));
        assertThat(db.queryForObject("""
                SELECT count(*) FROM app.interviews i JOIN app.application_access a ON a.id=i.application_id
                WHERE i.id=? AND i.status='SCHEDULED' AND i.ends_at>a.cutoff
                """, Integer.class, id)).isZero();
    }

    @Test
    void erasureCannotMissAnInflightSchedule() throws Exception {
        var p = pair();
        var approval = new ApplicationPrivacyService.Approval(UUID.randomUUID(),
                ApplicationPrivacyService.Scope.ACCOUNT_DELETION,UUID.randomUUID(),UUID.randomUUID());
        var instruction = register.register(p.recruiter(), approval);
        race(() -> privacy.revoke(p.recruiter(), instruction), () -> schedule(p, 0));
        assertThat(db.queryForObject("SELECT recruiter_id FROM app.jobs WHERE id=?", UUID.class, p.job())).isNull();
        assertThat(db.queryForObject("SELECT count(*) FROM app.interviews WHERE application_id=?",
                Integer.class, p.application())).isZero();
    }

    @Test
    void decisionWaitsForParentThenRechecksRevocationWithNewSnapshot() throws Exception {
        var p = pair();
        var id = schedule(p, 0);
        try (var executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var result = tx.execute(transaction -> {
                db.queryForObject("SELECT id FROM app.job_applications WHERE id=? FOR UPDATE", UUID.class, p.application());
                var waiting = executor.submit(() -> service.change(p.candidate(), id, 0, ACCEPTED, null, null, null));
                // Observe the actual blocked statement, rather than assuming a thread has acquired its locks.
                var deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                while (!db.queryForObject("""
                        SELECT EXISTS(SELECT FROM pg_stat_activity WHERE pg_backend_pid()=ANY(pg_blocking_pids(pid))
                            AND query LIKE '%app.job_applications%')
                        """, Boolean.class)) {
                    if (System.nanoTime() >= deadline) throw new AssertionError("Parent lock was not reached");
                    db.execute("SELECT pg_stat_clear_snapshot()");
                    java.util.concurrent.locks.LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(10));
                }
                db.update("UPDATE app.job_application_attachments SET purge_after=now()-interval '1 minute' WHERE application_id=?",
                        p.application());
                return waiting;
            });
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> result.get(8, TimeUnit.SECONDS))
                    .hasCauseInstanceOf(ResourceNotFoundException.class);
            assertThat(status(id)).isEqualTo("SCHEDULED");
        }
    }

    @Test
    void boundedRetentionSkipsAnOwnedParentAndPurgesAfterRelease() throws Exception {
        var p = pair();
        var id = schedule(p,0);
        db.update("""
                UPDATE app.job_application_attachments SET purge_after=now()-interval '1 minute',
                    retry_at=now()+interval '1 day' WHERE application_id=?
                """,p.application());
        try (var pool = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            tx.executeWithoutResult(transaction -> {
                db.queryForObject("SELECT id FROM app.job_applications WHERE id=? FOR UPDATE",UUID.class,p.application());
                try {
                    pool.submit(retention::processBatch).get(8,TimeUnit.SECONDS);
                } catch (Exception failure) {
                    throw new AssertionError("Retention did not skip locked parent",failure);
                }
                assertThat(status(id)).isEqualTo("SCHEDULED");
            });
        }
        retention.processBatch();
        assertThat(db.queryForObject("SELECT count(*) FROM app.interviews WHERE id=?",Integer.class,id)).isZero();
    }

    @Test
    void withdrawalAndApplicantErasureAcquireAccountBeforeParent() throws Exception {
        var p = pair();
        var id = schedule(p,0);
        var approval = new ApplicationPrivacyService.Approval(UUID.randomUUID(),
                ApplicationPrivacyService.Scope.ACCOUNT_DELETION,UUID.randomUUID(),UUID.randomUUID());
        var instruction = register.register(p.applicant(),approval);
        race(() -> privacy.revoke(p.applicant(),instruction),
                () -> applications.transition(new Scope(p.applicant(),null),p.application(),2,ApplicationStatus.WITHDRAWN));
        assertThat(db.queryForObject("SELECT applicant_id FROM app.job_applications WHERE id=?",UUID.class,p.application())).isNull();
        assertThat(db.queryForObject("SELECT count(*) FROM app.interviews WHERE id=?",Integer.class,id)).isZero();
    }
}
