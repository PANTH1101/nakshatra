package com.nakshatra.interview;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;

class InterviewMigrationTest {
    @Test
    void populatedV14UpgradeIsAdditiveAndRepeatStartupIsANoOp() {
        try (var pg = new PostgreSQLContainer<>("postgres:16-alpine")) {
            pg.start();
            var source = new DriverManagerDataSource(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword());
            var config = Flyway.configure().dataSource(source).schemas("app").defaultSchema("app");
            var before = config.target("14").load();
            assertThat(before.migrate().migrationsExecuted).isEqualTo(14);
            var db = new JdbcTemplate(source);
            var parent = InterviewFixture.submission(db);
            db.update("""
                    INSERT INTO app.user_verification_tokens(user_id,token_hash,expires_at,failed_attempts)
                    SELECT applicant_id,'synthetic-v14-fixture',now()+interval '10 minutes',3
                    FROM app.job_applications WHERE id=?
                    """, parent);
            var earlier = db.queryForList("""
                    SELECT version,checksum,success FROM app.flyway_schema_history WHERE version IS NOT NULL
                    ORDER BY installed_rank
                    """);
            var snapshot = db.queryForMap("SELECT * FROM app.job_applications WHERE id=?", parent);
            assertThat(db.queryForObject("SELECT to_regclass('app.interviews') IS NULL", Boolean.class)).isTrue();

            var next = config.target("15").load();
            assertThat(next.migrate().migrationsExecuted).isOne();
            next.validate();
            assertThat(next.info().current().getVersion().toString()).isEqualTo("15");
            assertThat(next.migrate().migrationsExecuted).isZero();
            assertThat(db.queryForList("""
                    SELECT version,checksum,success FROM app.flyway_schema_history
                    WHERE version IS NOT NULL AND version <> '15' ORDER BY installed_rank
                    """)).isEqualTo(earlier);
            assertThat(db.queryForMap("SELECT * FROM app.job_applications WHERE id=?", parent)).isEqualTo(snapshot);
            assertThat(db.queryForObject("SELECT failed_attempts FROM app.user_verification_tokens", Integer.class))
                    .isEqualTo(3);
            assertThat(db.queryForObject("SELECT count(*) FROM app.interviews", Integer.class)).isZero();
            assertThat(db.queryForObject("SELECT count(*) FROM app.interview_events", Integer.class)).isZero();
            assertThatThrownBy(() -> db.update("UPDATE app.job_applications SET status='SCHEDULED', revision=1 WHERE id=?", parent))
                    .isInstanceOf(DataIntegrityViolationException.class);

            var id = UUID.randomUUID();
            assertThat(db.update("""
                    INSERT INTO app.interviews(id,application_id,round_number,status,starts_at,ends_at,
                        zone_id,mode,venue,created_at,updated_at)
                    VALUES (?, ?, 1, 'SCHEDULED', '2027-05-03 10:00Z', '2027-05-03 11:00Z',
                        'UTC','IN_PERSON','Room A',now(),now())
                    """, id, parent)).isOne();
            assertThat(db.update("""
                    INSERT INTO app.interview_events(interview_id,sequence,kind,actor_role,to_status,
                        occurred_at,starts_at,ends_at,zone_id)
                    SELECT id,revision,'SCHEDULED','RECRUITER',status,created_at,starts_at,ends_at,zone_id
                    FROM app.interviews WHERE id=?
                    """, id)).isOne();
            assertThat(db.update("DELETE FROM app.job_applications WHERE id=?", parent)).isOne();
            assertThat(db.queryForObject("SELECT count(*) FROM app.interviews", Integer.class)).isZero();
            assertThat(db.queryForObject("SELECT count(*) FROM app.interview_events", Integer.class)).isZero();
        }
    }
}
