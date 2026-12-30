package com.nakshatra.interview.service;

import com.nakshatra.application.service.InterviewAccess;
import com.nakshatra.offer.service.OfferAvailability;
import com.nakshatra.application.service.InterviewAccess.Owner;
import com.nakshatra.interview.dto.InterviewQuery;
import com.nakshatra.interview.dto.InterviewResponse.*;
import com.nakshatra.interview.entity.*;
import com.nakshatra.interview.entity.InterviewEvent.ActorRole;
import com.nakshatra.interview.repository.InterviewEventRepository;
import com.nakshatra.interview.repository.InterviewRepository;
import com.nakshatra.job.dto.JobResponse.Page;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.stereotype.Service;

@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
public class InterviewQueries {
    private final JdbcTemplate db;
    private final InterviewAccess access;
    private final InterviewRepository rounds;
    private final InterviewEventRepository history;
    private final OfferAvailability offers;

    public InterviewQueries(JdbcTemplate db, InterviewAccess access, InterviewRepository rounds,
                            InterviewEventRepository history, OfferAvailability offers) {
        this.db = db;
        this.access = access;
        this.rounds = rounds;
        this.history = history;
        this.offers = offers;
    }

    // Only the detail path is allowed to load channel fields. SQL performs filtering before pagination.
    private static final String COLUMNS = """
            SELECT i.id,i.application_id,a.job_id,a.job_snapshot->>'title' AS title,
              a.job_snapshot->>'companyDisplayName' AS company,
              CASE WHEN ? THEN a.applicant_snapshot->>'fullName' END AS full_name,
              i.round_number,i.round_label,i.status,i.revision,i.starts_at,i.ends_at,i.zone_id,i.mode,
              i.proposed_start IS NOT NULL AS pending
            """;
    private static final String JOIN = """
            FROM app.interviews i JOIN app.application_access a ON a.id=i.application_id WHERE
            """;
    private static final String SOURCE = JOIN + InterviewAccess.SNAPSHOT + " AND ";
    private static final String UPCOMING = """
            ((i.status='SCHEDULED' AND i.starts_at>?) OR (i.status='ACCEPTED' AND i.ends_at>?))
            """;
    private static final String STATUS = """
            (CASE WHEN i.status='SCHEDULED' AND i.starts_at<=? THEN 'EXPIRED' ELSE i.status END)
            """;

    private static Summary summary(ResultSet row, Instant now) throws SQLException {
        var start = row.getTimestamp("starts_at").toInstant();
        var end = row.getTimestamp("ends_at").toInstant();
        var status = InterviewStatus.valueOf(row.getString("status")).effectiveAt(start, now);
        return new Summary(row.getObject("id",UUID.class),row.getObject("application_id",UUID.class),
                row.getObject("job_id",UUID.class),row.getString("title"),row.getString("company"),
                row.getString("full_name"),row.getInt("round_number"),row.getString("round_label"),
                status,row.getLong("revision"),start,end,row.getString("zone_id"),
                InterviewMode.valueOf(row.getString("mode")),row.getBoolean("pending") && now.isBefore(start),
                status == InterviewStatus.ACCEPTED && !now.isBefore(end));
    }

    private Instant readTime() {
        return db.queryForObject("SELECT transaction_timestamp()", java.time.OffsetDateTime.class).toInstant();
    }

    public Page<Summary> list(Owner owner, InterviewQuery query) {
        if (query.jobId() != null && (!owner.recruiter() || !db.queryForObject(
                "SELECT EXISTS(SELECT FROM app.jobs WHERE id=? AND recruiter_id=?)",
                Boolean.class,query.jobId(),owner.user()))) throw InterviewAccess.missing();
        return page(owner,query,null,readTime());
    }

    public Page<Summary> history(Owner owner, UUID application, InterviewQuery query) {
        access.resolve(owner,application,null);
        return page(owner,query,application,readTime());
    }

    public Scheduling eligibility(Owner owner, UUID job, UUID application, InterviewQuery query) {
        var parent = access.resolve(owner,application,job);
        var now = readTime();
        var current = db.queryForList("SELECT id FROM app.interviews i WHERE application_id=? AND "
                + "(i.status='ACCEPTED' OR (i.status='SCHEDULED' AND i.starts_at>?))", UUID.class,
                application, java.sql.Timestamp.from(now)).stream().findFirst().orElse(null);
        String reason = !parent.eligible() ? "NOT_SHORTLISTED" : current != null ? "ACTIVE_INTERVIEW"
                : offers.pendingOffer(application,now) ? "ACTIVE_OFFER"
                : parent.cutoff().isBefore(now.plusSeconds(45 * 60)) ? "INSUFFICIENT_TIME" : null;
        return new Scheduling(page(owner,query,application,now),reason == null,parent.revision(),reason,current);
    }

    private Page<Summary> page(Owner owner, InterviewQuery query, UUID application, Instant now) {
        var where = new StringBuilder(SOURCE).append(owner.predicate());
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
        var clock = java.sql.Timestamp.from(now);
        boolean upcoming = query.view() == InterviewQuery.View.UPCOMING;
        if (query.view() != InterviewQuery.View.ALL) {
            where.append(upcoming ? " AND " : " AND NOT ").append(UPCOMING);
            args.add(clock);
            args.add(clock);
        }
        if (query.status() != null) {
            where.append(" AND ").append(STATUS).append("=?");
            args.add(clock);
            args.add(query.status().name());
        }
        long count = db.queryForObject("SELECT count(*) " + where,Long.class,args.toArray());
        var bounds = query.pagination();
        String order = upcoming ? " ORDER BY i.starts_at,i.id" : " ORDER BY i.starts_at DESC,i.id DESC";
        args.addFirst(owner.recruiter());
        args.add(bounds.size());
        args.add(bounds.offset());
        var rows = db.query(COLUMNS + where + order + " LIMIT ? OFFSET ?", (rs,n) -> summary(rs,now),args.toArray());
        return Page.of(rows,bounds.page(),bounds.size(),count);
    }

    public Detail detail(Owner owner, UUID id) {
        return detailAt(owner,id,readTime(),InterviewAccess.SNAPSHOT);
    }

    Detail afterWrite(Owner owner, UUID id) {
        return detailAt(owner,id,access.now(),InterviewAccess.VISIBLE);
    }

    private Detail detailAt(Owner owner, UUID id, Instant now, String visibility) {
        var item = db.query(COLUMNS + ",a.job_snapshot->>'location' AS location " + JOIN + visibility + " AND " + owner.predicate() + " AND i.id=?",
                (rs,n) -> new Located(summary(rs,now),rs.getString("location")),owner.recruiter(),owner.user(),id)
                .stream().findFirst().orElseThrow(InterviewAccess::missing);
        var row = item.summary();
        var i = rounds.find(row.applicationId(),id).orElseThrow(InterviewAccess::missing);
        boolean show = row.status().open() && (owner.recruiter()
                || (row.status()==InterviewStatus.ACCEPTED && now.isBefore(row.endsAt())));
        var actor = owner.recruiter() ? ActorRole.RECRUITER : ActorRole.APPLICANT;
        var events = new ArrayList<>(history.history(row.applicationId(),id).stream().map(Event::from).toList());
        if (i.status()!=row.status()) {
            events.add(new Event(i.revision()+1, InterviewEvent.Kind.EXPIRED, ActorRole.SYSTEM, i.status(),
                    InterviewStatus.EXPIRED, row.startsAt(), null));
        }
        InterviewSlot proposal = null;
        if (row.requestPending()) {
            var elapsed = Duration.between(row.startsAt(),row.endsAt());
            proposal = new InterviewSlot(i.proposedStart(),i.proposedStart().plus(elapsed),i.proposedZone());
        }
        return new Detail(row,i.createdAt(),i.updatedAt(),proposal,i.actions(actor,now),events,
                row.mode()==InterviewMode.IN_PERSON ? item.location() : null,
                show ? i.venue() : null, show ? i.meetingUrl() : null, show ? i.phoneInstructions() : null);
    }

    private record Located(Summary summary, String location) {}
}
