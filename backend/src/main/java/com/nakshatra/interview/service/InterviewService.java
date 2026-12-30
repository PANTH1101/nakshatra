package com.nakshatra.interview.service;

import static com.nakshatra.interview.entity.InterviewEvent.ActorRole.*;
import static com.nakshatra.interview.entity.InterviewEvent.Kind.*;

import com.nakshatra.application.service.InterviewAccess;
import com.nakshatra.application.service.InterviewAccess.Owner;
import com.nakshatra.application.service.InterviewAccess.Parent;
import com.nakshatra.common.exception.ConflictException;
import com.nakshatra.common.exception.InvalidRequestException;
import com.nakshatra.interview.entity.Interview;
import com.nakshatra.interview.entity.InterviewEvent;
import com.nakshatra.interview.entity.InterviewEvent.ActorRole;
import com.nakshatra.interview.entity.InterviewEvent.Kind;
import com.nakshatra.interview.entity.InterviewMode;
import com.nakshatra.interview.entity.InterviewSlot;
import com.nakshatra.interview.entity.InterviewStatus;
import com.nakshatra.interview.repository.InterviewEventRepository;
import com.nakshatra.interview.repository.InterviewRepository;
import java.time.Duration;
import java.time.Instant;
import com.nakshatra.offer.service.OfferAvailability;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.context.ApplicationEventPublisher;
import com.nakshatra.interview.notification.InterviewUpdate;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(isolation = Isolation.READ_COMMITTED)
public class InterviewService {
    public record Offer(InterviewSlot slot, InterviewMode mode, String label, String details) {
        @Override public String toString() { return "Private interview offer"; }
    }

    private final InterviewAccess access;
    private final OfferAvailability offerAvailability;
    private final InterviewRepository rounds;
    private final InterviewEventRepository events;
    private final JdbcTemplate db;
    private final ApplicationEventPublisher publisher;

    public InterviewService(InterviewAccess access, InterviewRepository rounds,
                            InterviewEventRepository events, JdbcTemplate db, ApplicationEventPublisher publisher,
                            OfferAvailability offerAvailability) {
        this.publisher = publisher;
        this.offerAvailability = offerAvailability;
        this.access = access;
        this.rounds = rounds;
        this.events = events;
        this.db = db;
    }

    public static ConflictException conflict() {
        return new ConflictException("Interview unavailable for this action. Refresh and try again.");
    }

    public UUID schedule(UUID recruiter, UUID job, UUID application, long expected, Offer offer) {
        var parent = access.lock(new Owner(recruiter, true), application, job);
        var prior = rounds.lockOpen(application);
        var now = access.now();
        requireEligible(parent, now);
        if (parent.revision() != expected || offerAvailability.pendingOffer(application,now)) throw conflict();
        prior.ifPresent(i -> {
            if (i.effectiveStatus(now) != InterviewStatus.EXPIRED) throw conflict();
            record(i, EXPIRED, SYSTEM, now, null, null);
        });
        int number = db.queryForObject("""
                SELECT coalesce(max(round_number),0)+1 FROM app.interviews WHERE application_id=?
                """, Integer.class, application);
        var interview = prepare(parent, number, offer, now, null);
        try {
            rounds.insert(interview);
            save(InterviewEvent.invitation(interview));
        } catch (DataIntegrityViolationException collision) {
            if (!(collision.getMostSpecificCause() instanceof java.sql.SQLException failure)
                    || !"23505".equals(failure.getSQLState())) throw collision;
            throw conflict();
        }
        return interview.id();
    }

    public void change(Owner owner, UUID id, long revision, Kind decision, Offer replacement,
                       OffsetDateTime proposedStart, String proposedZone) {
        var actor = owner.recruiter() ? RECRUITER : APPLICANT;
        UUID application = db.queryForList("""
                SELECT i.application_id FROM app.interviews i JOIN app.application_access a ON a.id=i.application_id
                WHERE i.id=? AND
                """ + owner.predicate() + " AND " + InterviewAccess.VISIBLE, UUID.class, id, owner.user())
                .stream().findFirst().orElseThrow(InterviewAccess::missing);
        var parent = access.lock(owner, application, null);
        var current = rounds.lock(application, id);
        var now = access.now();
        requireEligible(parent, now);
        if (current.revision() != revision || !current.actions(actor, now).contains(decision)) throw conflict();
        Interview next = null;
        InterviewSlot request = null;
        if (decision == RESCHEDULED) {
            next = prepare(parent, current.roundNumber(), replacement, now, id);
        } else if (decision == RESCHEDULE_REQUESTED) {
            var slot = current.slot();
            int minutes = Math.toIntExact(Duration.between(slot.startsAt(), slot.endsAt()).toMinutes());
            request = InterviewSlot.of(proposedStart, proposedZone, minutes);
            validate(request, parent, now);
            if (request.startsAt().equals(slot.startsAt())) throw new InvalidRequestException("Choose another start time");
        }
        record(current, decision, actor, now, next, request);
    }

    private static void requireEligible(Parent parent, Instant now) {
        if (!now.isBefore(parent.cutoff())) throw InterviewAccess.missing();
        if (!parent.eligible()) throw conflict();
    }

    private static void validate(InterviewSlot slot, Parent parent, Instant now) {
        slot.validateWindow(now);
        if (slot.endsAt().isAfter(parent.cutoff())) throw conflict();
    }

    private Interview prepare(Parent parent, int number, Offer offer, Instant now, UUID replacing) {
        var slot = offer.slot();
        validate(slot, parent, now);
        var invite = new Interview(parent.id(), number, slot, offer.mode(), offer.label(), offer.details(), now);
        // Separate READ COMMITTED statement after the account locks. Proposals never reserve time.
        boolean busy = db.queryForObject("""
                SELECT EXISTS (SELECT FROM app.interviews i JOIN app.application_access a ON a.id=i.application_id
                    WHERE i.id IS DISTINCT FROM ?::uuid AND (a.applicant_id IN (?,?) OR a.recruiter_id IN (?,?))
                    AND (i.status='ACCEPTED' OR (i.status='SCHEDULED' AND i.starts_at>?))
                    AND i.starts_at < ? AND i.ends_at > ? AND
                """ + InterviewAccess.VISIBLE + ")", Boolean.class, replacing, parent.applicant(), parent.recruiter(),
                parent.applicant(), parent.recruiter(), OffsetDateTime.ofInstant(now, java.time.ZoneOffset.UTC),
                java.sql.Timestamp.from(slot.endsAt()), java.sql.Timestamp.from(slot.startsAt()));
        if (busy) throw conflict();
        return invite;
    }

    void record(Interview current, Kind kind, ActorRole actor, Instant now, Interview replacement, InterviewSlot proposal) {
        var event = current.decide(kind, actor, now, replacement, proposal);
        save(event);
    }

    private void save(InterviewEvent event) {
        events.append(event);
        rounds.flush();
        InterviewUpdate.from(event).ifPresent(publisher::publishEvent);
    }
}
