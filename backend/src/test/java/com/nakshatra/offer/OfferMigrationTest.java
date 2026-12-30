package com.nakshatra.offer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nakshatra.application.entity.ApplicationStatus;
import com.nakshatra.common.exception.ConflictException;
import com.nakshatra.job.entity.EmploymentType;
import com.nakshatra.job.entity.SalaryPeriod;
import com.nakshatra.offer.entity.Offer;
import com.nakshatra.offer.entity.OfferStatus;
import com.nakshatra.offer.entity.OfferTerms;
import com.nakshatra.offer.repository.OfferRepository;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;

class OfferMigrationTest {
    @Test
    void freshInstallationEnforcesOfferSlotTermsAndLifecycle() {
        try (var pg = new PostgreSQLContainer<>("postgres:16-alpine")) {
            pg.start();
            var ds = new DriverManagerDataSource(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword());
            assertThat(Flyway.configure().dataSource(ds).schemas("app").load().migrate().migrationsExecuted)
                    .isEqualTo(16);
            var db = new JdbcTemplate(ds);
            var parent = OfferFixture.parent(db);
            var offers = new OfferRepository(db);
            var now = db.queryForObject("SELECT clock_timestamp()", OffsetDateTime.class).toInstant();
            var expiry = now.plus(7, ChronoUnit.DAYS);
            var terms = new OfferTerms(new BigDecimal("1200.15"), "INR", SalaryPeriod.MONTHLY,
                    EmploymentType.FULL_TIME, LocalDate.of(2030, 1, 1), "Surat", List.of("Health"), null);
            var pending = offers.insert(parent.application(), terms, now, expiry);
            assertThat(pending.terms()).isEqualTo(terms);
            assertThat(pending.effectiveAt(expiry.minusNanos(1000))).isEqualTo(OfferStatus.PENDING);
            assertThat(pending.effectiveAt(expiry)).isEqualTo(OfferStatus.EXPIRED);
            assertThatThrownBy(() -> offers.insert(parent.application(), terms, now, expiry))
                    .isInstanceOf(DataIntegrityViolationException.class);
            assertThatThrownBy(() -> db.update("UPDATE app.offers SET amount=1 WHERE id=?", pending.id()))
                    .isInstanceOf(DataIntegrityViolationException.class);
            assertThat(offers.resolve(pending, OfferStatus.WITHDRAWN, now, Offer.Reason.REPLACED)).isPresent();
            var next = offers.insert(parent.application(), terms, now, expiry);
            assertThat(offers.resolve(next, OfferStatus.ACCEPTED, now, null)).isPresent();
            assertThatThrownBy(() -> db.update("UPDATE app.offers SET status='DECLINED' WHERE id=?", next.id()))
                    .isInstanceOf(DataIntegrityViolationException.class);
            assertThatThrownBy(() -> offers.insert(parent.application(), terms, now, expiry))
                    .isInstanceOf(DataIntegrityViolationException.class);
            assertThatThrownBy(() -> ApplicationStatus.SHORTLISTED.requireTransition(ApplicationStatus.HIRED, false))
                    .isInstanceOf(ConflictException.class);
            assertThatThrownBy(() -> ApplicationStatus.SHORTLISTED.requireTransition(ApplicationStatus.HIRED, true))
                    .isInstanceOf(ConflictException.class);
        }
    }

    @Test
    void populatedV15UpgradeKeepsHistoryChecksumsAndHiringDoesNotShortenCutoff() {
        try (var pg = new PostgreSQLContainer<>("postgres:16-alpine")) {
            pg.start();
            var ds = new DriverManagerDataSource(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword());
            var config = Flyway.configure().dataSource(ds).schemas("app");
            assertThat(config.target("15").load().migrate().migrationsExecuted).isEqualTo(15);
            var db = new JdbcTemplate(ds);
            var parent = OfferFixture.parent(db);
            var before = db.queryForMap("SELECT * FROM app.application_access WHERE id=?", parent.application());
            String previous = "SELECT version,checksum,success FROM app.flyway_schema_history WHERE version <> '16' ORDER BY installed_rank";
            var checksums = db.queryForList(previous);
            var next = config.target("16").load();
            assertThat(next.migrate().migrationsExecuted).isOne();
            next.validate();
            assertThat(next.migrate().migrationsExecuted).isZero();
            assertThat(db.queryForList(previous)).isEqualTo(checksums);
            assertThat(db.queryForMap("SELECT * FROM app.application_access WHERE id=?", parent.application())).isEqualTo(before);
            db.update("""
                    UPDATE app.job_applications SET status='HIRED', revision=3, updated_at=now(),terminal_at=now()
                    WHERE id=?
                    """, parent.application());
            assertThat(db.queryForObject("SELECT cutoff FROM app.application_access WHERE id=?", OffsetDateTime.class,
                    parent.application()).toInstant()).isEqualTo(((java.sql.Timestamp) before.get("cutoff")).toInstant());
            assertThat(db.update("""
                    INSERT INTO app.job_application_status_history(application_id,sequence,actor_role,from_status,to_status,occurred_at)
                    VALUES (?,3,'APPLICANT','SHORTLISTED','HIRED',now())
                    """, parent.application())).isOne();
            assertThatThrownBy(() -> db.update("""
                    INSERT INTO app.job_application_status_history(application_id,sequence,actor_role,from_status,to_status,occurred_at)
                    VALUES (?,4,'RECRUITER','SHORTLISTED','HIRED',now())
                    """, parent.application())).isInstanceOf(DataIntegrityViolationException.class);
        }
    }
}
