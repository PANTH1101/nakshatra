package com.nakshatra.offer.service;

import com.nakshatra.application.repository.ApplicationRepository;
import com.nakshatra.application.service.InterviewAccess;
import com.nakshatra.application.service.InterviewAccess.Owner;
import com.nakshatra.application.service.InterviewAccess.Parent;
import com.nakshatra.common.exception.ConflictException;
import com.nakshatra.common.exception.InvalidRequestException;
import com.nakshatra.offer.dto.OfferRequest.*;
import com.nakshatra.offer.dto.OfferResponse.Detail;
import com.nakshatra.offer.entity.Offer;
import com.nakshatra.offer.entity.Offer.Reason;
import com.nakshatra.offer.entity.OfferStatus;
import com.nakshatra.offer.notification.OfferUpdate;
import com.nakshatra.offer.repository.OfferRepository;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class OfferService {
    private final OfferQueries queries;
    private final InterviewAccess access;
    private final OfferRepository offers;
    private final ApplicationRepository applications;
    private final OfferAvailability availability;
    private final ApplicationEventPublisher events;

    public OfferService(OfferQueries queries, InterviewAccess access, OfferRepository offers,
                        ApplicationRepository applications, OfferAvailability availability, ApplicationEventPublisher events) {
        this.queries = queries;
        this.access = access;
        this.offers = offers;
        this.applications = applications;
        this.availability = availability;
        this.events = events;
    }

    public Detail issue(UUID recruiter, UUID job, UUID application, Issue input) {
        var owner = new Owner(recruiter, true);
        var parent = queries.parent(owner,application,job,true);
        var existing = offers.lockPending(application);
        var now = access.now();
        requireEligible(parent,input.expectedApplicationRevision(),now);
        requireResolvedInterviews(parent,now);
        // Expiry is already effective for reads. Release the stored index slot atomically with issuance.
        existing.ifPresent(prior -> {
            if (prior.effectiveAt(now) != OfferStatus.EXPIRED) throw conflict();
            resolve(prior,OfferStatus.EXPIRED,now,null);
        });
        return insert(owner,parent,input,now);
    }

    public Detail replace(UUID recruiter, UUID id, Replacement input) {
        var owner = new Owner(recruiter, true);
        var locked = lockPending(owner,id,input.revision());
        requireResolvedInterviews(locked.parent(),locked.now());
        resolve(locked.offer(),OfferStatus.WITHDRAWN,locked.now(),Reason.REPLACED);
        return insert(owner,locked.parent(),new Issue(input.revision().expectedApplicationRevision(),
                input.terms(),input.deadline()),locked.now());
    }

    public Detail withdraw(UUID recruiter, UUID id, Revision input) {
        var owner = new Owner(recruiter,true);
        var locked = lockPending(owner,id,input);
        var updated = resolve(locked.offer(),OfferStatus.WITHDRAWN,locked.now(),Reason.RECRUITER);
        notice(updated,false);
        return queries.detail(owner,id);
    }

    public Detail respond(UUID applicant, UUID id, Revision input, boolean accept) {
        var owner = new Owner(applicant,false);
        var locked = lockPending(owner,id,input);
        if (accept) requireResolvedInterviews(locked.parent(),locked.now());
        var updated = resolve(locked.offer(),accept ? OfferStatus.ACCEPTED : OfferStatus.DECLINED,locked.now(),null);
        if (accept) {
            applications.hireFromOffer(applicant,locked.parent().id(),id,locked.parent().revision(),
                    OffsetDateTime.ofInstant(locked.now(),ZoneOffset.UTC));
        }
        notice(updated,true);
        return queries.detail(owner,id);
    }

    private record Locked(Parent parent, Offer offer, Instant now) {}

    private Locked lockPending(Owner owner, UUID id, Revision revision) {
        var parent = queries.parent(owner,queries.parentId(owner,id),null,true);
        var offer = offers.lock(parent.id(),id).orElseThrow(OfferQueries::missing);
        var now = access.now();
        requireEligible(parent,revision.expectedApplicationRevision(),now);
        if (offer.revision() != revision.expectedRevision() || offer.effectiveAt(now) != OfferStatus.PENDING
                || offer.expiresAt().isAfter(parent.cutoff())) throw conflict();
        return new Locked(parent,offer,now);
    }

    private Detail insert(Owner owner, Parent parent, Issue input, Instant now) {
        var deadline = input.deadline() == null ? OfferAvailability.defaultDeadline(parent,now)
                : input.deadline().truncatedTo(ChronoUnit.MICROS);
        if (!deadline.isAfter(now) || deadline.isAfter(OfferAvailability.latestDeadline(parent,now))) {
            throw new InvalidRequestException("Offer deadline must be in the future, within 30 days and within the application cutoff");
        }
        Offer created;
        try {
            created = offers.insert(parent.id(),input.terms(),now,deadline);
        } catch (DuplicateKeyException collision) {
            throw conflict();
        }
        notice(created,false);
        return queries.detail(owner,created.id());
    }

    private Offer resolve(Offer offer, OfferStatus status, Instant now, Reason reason) {
        return offers.resolve(offer,status,now,reason).orElseThrow(OfferService::conflict);
    }

    private void notice(Offer offer, boolean recruiter) {
        events.publishEvent(new OfferUpdate(offer.id(),offer.revision(),offer.status(),recruiter));
    }

    private static void requireEligible(Parent parent, long revision, Instant now) {
        if (!now.isBefore(parent.cutoff())) throw OfferQueries.missing();
        if (!parent.eligible() || parent.revision() != revision) throw conflict();
    }

    private void requireResolvedInterviews(Parent parent, Instant now) {
        if (availability.unresolvedInterview(parent.id(),now)) throw conflict();
    }

    static ConflictException conflict() {
        return new ConflictException("Offer unavailable for this action. Refresh and try again.");
    }
}
