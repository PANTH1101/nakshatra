package com.nakshatra.offer.service;

import com.nakshatra.application.entity.ApplicationStatus;
import com.nakshatra.application.service.InterviewAccess;
import com.nakshatra.application.service.InterviewAccess.Owner;
import com.nakshatra.application.service.InterviewAccess.Parent;
import com.nakshatra.common.exception.ResourceNotFoundException;
import com.nakshatra.job.dto.JobResponse.Page;
import com.nakshatra.offer.dto.OfferQuery;
import com.nakshatra.offer.dto.OfferResponse.*;
import com.nakshatra.offer.entity.Offer;
import com.nakshatra.offer.entity.OfferStatus;
import com.nakshatra.offer.repository.OfferRepository;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
public class OfferQueries {
    private static final String JOIN = " FROM app.offers o JOIN app.application_access a ON a.id=o.application_id";
    private static final String CONTEXT = """
            a.job_id, a.job_snapshot->>'title' AS title, a.job_snapshot->>'companyDisplayName' AS company,
            a.status AS application_status, a.revision AS application_revision
            """;
    private static final String HEADERS = """
            o.id,o.application_id,o.issued_at,o.expires_at,o.revision,
            (CASE WHEN o.status='PENDING' AND o.expires_at<=transaction_timestamp() THEN 'EXPIRED'
                ELSE o.status END)
            """;
    private final JdbcTemplate db;
    private final InterviewAccess access;
    private final OfferAvailability availability;

    public OfferQueries(JdbcTemplate db, InterviewAccess access, OfferAvailability availability) {
        this.db = db;
        this.access = access;
        this.availability = availability;
    }

    public static ResourceNotFoundException missing() {
        return new ResourceNotFoundException("Offer unavailable");
    }

    public UUID parentId(Owner owner, UUID offerId) {
        return db.query("SELECT a.id" + JOIN + " WHERE o.id=? AND " + owner.predicate() + " AND " + InterviewAccess.VISIBLE,
                (row, n) -> row.getObject(1, UUID.class), offerId, owner.user()).stream().findFirst().orElseThrow(OfferQueries::missing);
    }

    public Parent parent(Owner owner, UUID id, UUID job, boolean lock) {
        try {
            return lock ? access.lock(owner,id,job) : access.resolve(owner,id,job);
        } catch (ResourceNotFoundException unavailable) {
            throw missing();
        }
    }

    public Page<Summary> list(Owner owner, OfferQuery query) {
        if (query.jobId() != null && !Boolean.TRUE.equals(db.queryForObject(
                "SELECT EXISTS(SELECT FROM app.jobs WHERE id=? AND recruiter_id=?)",
                Boolean.class,query.jobId(),owner.user()))) throw missing();
        return page(owner, null, query);
    }

    public Page<Summary> applicantHistory(UUID applicant, UUID application, OfferQuery query) {
        var owner = new Owner(applicant,false);
        parent(owner,application,null,false);
        return page(owner,application,query);
    }

    public Eligibility eligibility(Owner owner, UUID job, UUID application, OfferQuery query) {
        var parent = parent(owner,application,job,false);
        var now = db.queryForObject("SELECT transaction_timestamp()", OffsetDateTime.class).toInstant();
        String reason = !parent.eligible() ? "NOT_SHORTLISTED"
                : !now.isBefore(parent.cutoff()) ? "NO_RESPONSE_WINDOW"
                : availability.unresolvedInterview(application, now) ? "UNRESOLVED_INTERVIEW"
                : availability.pendingOffer(application, now) ? "ACTIVE_OFFER" : null;
        return new Eligibility(page(owner,application,query),reason == null,reason,parent.revision(),
                reason == null ? OfferAvailability.defaultDeadline(parent, now) : null,
                reason == null ? OfferAvailability.latestDeadline(parent, now) : null);
    }

    public Detail detail(Owner owner, UUID id) {
        var row = db.query("SELECT o.*, " + CONTEXT + ", statement_timestamp() AS as_of" + JOIN
                + " WHERE o.id=? AND " + owner.predicate() + " AND " + InterviewAccess.VISIBLE, (r,n) ->
                new DetailRow(OfferRepository.read(r,n),r.getObject("job_id",UUID.class),r.getString("title"),r.getString("company"),
                        ApplicationStatus.valueOf(r.getString("application_status")),r.getLong("application_revision"),
                        r.getTimestamp("as_of").toInstant()),id,owner.user()).stream().findFirst().orElseThrow(OfferQueries::missing);
        var offer = row.offer();
        var status = offer.effectiveAt(row.now());
        List<String> actions = List.of();
        if (status == OfferStatus.PENDING && row.status() == ApplicationStatus.SHORTLISTED) {
            if (owner.recruiter()) {
                actions = availability.unresolvedInterview(offer.applicationId(),row.now())
                        ? List.of("WITHDRAW") : List.of("WITHDRAW","REPLACE");
            } else {
                actions = List.of("ACCEPT","DECLINE");
            }
        }
        return new Detail(new Summary(id,offer.applicationId(),row.job(),row.title(),row.company(),status,offer.revision(),
                offer.issuedAt(),offer.expiresAt()),offer.terms(),
                status == OfferStatus.EXPIRED ? offer.expiresAt() : offer.resolvedAt(), offer.reason(),
                row.status(),row.revision(),actions);
    }

    private record DetailRow(Offer offer, UUID job, String title, String company, ApplicationStatus status,
                             long revision, Instant now) {}

    private Page<Summary> page(Owner owner, UUID application, OfferQuery query) {
        StringBuilder where = new StringBuilder(" WHERE ").append(owner.predicate()).append(" AND ").append(InterviewAccess.SNAPSHOT);
        var args = new ArrayList<Object>();
        args.add(owner.user());
        if (application != null) {
            where.append(" AND a.id=?");
            args.add(application);
        }
        if (query.jobId() != null) {
            where.append(" AND a.job_id=?");
            args.add(query.jobId());
        }
        if (query.status() != null) {
            where.append("""
                     AND (CASE WHEN o.status='PENDING' AND o.expires_at<=transaction_timestamp()
                              THEN 'EXPIRED' ELSE o.status END)=?
                    """);
            args.add(query.status().name());
        }
        long total = db.queryForObject("SELECT count(*)" + JOIN + where, Long.class, args.toArray());
        var p = query.pagination();
        args.add(p.size());
        args.add(p.offset());
        var items = db.query("SELECT " + HEADERS + " AS effective_status," + CONTEXT + JOIN + where
                + " ORDER BY o.issued_at DESC,o.id DESC LIMIT ? OFFSET ?", OfferQueries::summary,args.toArray());
        return Page.of(items,p.page(),p.size(),total);
    }

    private static Summary summary(ResultSet row, int index) throws SQLException {
        return new Summary(row.getObject("id",UUID.class),row.getObject("application_id",UUID.class),
                row.getObject("job_id",UUID.class),row.getString("title"),row.getString("company"),
                OfferStatus.valueOf(row.getString("effective_status")),row.getLong("revision"),
                row.getTimestamp("issued_at").toInstant(),row.getTimestamp("expires_at").toInstant());
    }
}
