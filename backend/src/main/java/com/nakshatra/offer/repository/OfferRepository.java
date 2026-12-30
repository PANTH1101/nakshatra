package com.nakshatra.offer.repository;

import com.nakshatra.job.entity.EmploymentType;
import com.nakshatra.job.entity.SalaryPeriod;
import com.nakshatra.offer.entity.Offer;
import com.nakshatra.offer.entity.Offer.Reason;
import com.nakshatra.offer.entity.OfferStatus;
import com.nakshatra.offer.entity.OfferTerms;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class OfferRepository {
    private final JdbcTemplate db;

    public OfferRepository(JdbcTemplate db) { this.db = db; }

    public Optional<Offer> lockPending(UUID applicationId) {
        return db.query("SELECT * FROM app.offers WHERE application_id=? AND status='PENDING' FOR UPDATE",
                OfferRepository::read, applicationId).stream().findFirst();
    }

    public Optional<Offer> lock(UUID applicationId, UUID offerId) {
        return db.query("SELECT * FROM app.offers WHERE application_id=? AND id=? FOR UPDATE",
                OfferRepository::read, applicationId, offerId).stream().findFirst();
    }

    public Offer insert(UUID applicationId, OfferTerms terms, Instant now, Instant deadline) {
        return db.queryForObject("""
                INSERT INTO app.offers(id,application_id,status,revision,issued_at,expires_at,amount,currency,
                    salary_period,employment_type,joining_date,location,benefits,additional_terms)
                VALUES (?,?,'PENDING',0,?,?,?,?,?,?,?,?,?::text[],?) RETURNING *
                """, OfferRepository::read, UUID.randomUUID(), applicationId, Timestamp.from(now), Timestamp.from(deadline),
                terms.amount(), terms.currency(), terms.salaryPeriod().name(), terms.employmentType().name(),
                terms.joiningDate(), terms.location(), terms.benefits().toArray(String[]::new), terms.additionalTerms());
    }

    public Optional<Offer> resolve(Offer current, OfferStatus status, Instant now, Reason reason) {
        return db.query("""
                UPDATE app.offers SET status=?, revision=revision+1, resolved_at=?, reason=?
                WHERE id=? AND status='PENDING' AND revision=? RETURNING *
                """, OfferRepository::read, status.name(), Timestamp.from(now), reason == null ? null : reason.name(),
                current.id(), current.revision()).stream().findFirst();
    }

    public static Offer read(ResultSet row, int index) throws SQLException {
        var resolved = row.getTimestamp("resolved_at");
        var reason = row.getString("reason");
        var terms = new OfferTerms(row.getBigDecimal("amount"), row.getString("currency"),
                SalaryPeriod.valueOf(row.getString("salary_period")), EmploymentType.valueOf(row.getString("employment_type")),
                row.getObject("joining_date", LocalDate.class), row.getString("location"),
                List.of((String[]) row.getArray("benefits").getArray()), row.getString("additional_terms"));
        return new Offer(row.getObject("id", UUID.class), row.getObject("application_id", UUID.class),
                OfferStatus.valueOf(row.getString("status")), row.getLong("revision"),
                row.getTimestamp("issued_at").toInstant(), row.getTimestamp("expires_at").toInstant(),
                resolved == null ? null : resolved.toInstant(), reason == null ? null : Reason.valueOf(reason), terms);
    }
}
