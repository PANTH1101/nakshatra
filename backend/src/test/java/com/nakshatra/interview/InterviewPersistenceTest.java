package com.nakshatra.interview;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nakshatra.interview.entity.Interview;
import com.nakshatra.interview.entity.InterviewEvent;
import com.nakshatra.interview.entity.InterviewEvent.ActorRole;
import com.nakshatra.interview.entity.InterviewEvent.Kind;
import com.nakshatra.interview.entity.InterviewMode;
import com.nakshatra.interview.entity.InterviewSlot;
import com.nakshatra.interview.entity.InterviewStatus;
import com.nakshatra.interview.repository.InterviewEventRepository;
import com.nakshatra.interview.repository.InterviewRepository;
import jakarta.persistence.EntityManager;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@DataJpaTest(showSql = false)
@ActiveProfiles("test")
@Testcontainers
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({InterviewRepository.class, InterviewEventRepository.class})
class InterviewPersistenceTest {
    @Container
    static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.flyway.url", postgres::getJdbcUrl);
        registry.add("spring.flyway.user", postgres::getUsername);
        registry.add("spring.flyway.password", postgres::getPassword);
        registry.add("spring.flyway.default-schema", () -> "app");
        registry.add("spring.flyway.schemas", () -> "app");
    }

    @Autowired private Flyway flyway;
    @Autowired private JdbcTemplate db;
    @Autowired private EntityManager em;
    @Autowired private InterviewRepository interviews;
    @Autowired private InterviewEventRepository events;

    private static final Instant NOW = Instant.parse("2027-02-10T10:30:00Z");
    private static final InterviewSlot SLOT = InterviewSlot.of(
            OffsetDateTime.parse("2027-02-11T16:00+05:30"), "Asia/Kolkata", 45);

    @Test
    void freshDatabaseValidatesAllSixteenMigrationsAndHibernateMappings() {
        flyway.validate();
        // Flyway also registers a non-versioned schema creation marker on a fresh install.
        assertThat(flyway.info().applied()).filteredOn(m -> m.getVersion() != null)
                .extracting(m -> m.getVersion().toString())
                .containsExactly("1","2","3","4","5","6","7","8","9","10","11","12","13","14","15","16");
        assertThat(flyway.info().current().getVersion().toString()).isEqualTo("16");
        assertThat(flyway.info().pending()).isEmpty();
        assertThat(db.queryForObject("""
                SELECT count(*) FROM app.flyway_schema_history WHERE version IS NOT NULL AND success
                """, Integer.class)).isEqualTo(16);
        assertThat(em.getMetamodel().entity(Interview.class).getVersion(long.class).getName()).isEqualTo("revision");
        assertThat(em.getMetamodel().entity(InterviewEvent.class).getIdType().getJavaType())
                .isEqualTo(InterviewEvent.Key.class);
    }

    @Test
    void invitationAndOrderedHistoryRoundTripWithScopedReads() {
        var parent = InterviewFixture.submission(db);
        var invite = new Interview(parent, 1, SLOT, InterviewMode.ONLINE,
                "  Technical round  ", "https://meet.example.invalid/room", NOW);
        interviews.insert(invite);
        events.append(InterviewEvent.invitation(invite));
        em.flush();
        em.clear();

        var loaded = interviews.find(parent, invite.id()).orElseThrow();
        assertThat(loaded.id()).isEqualTo(invite.id());
        assertThat(loaded.applicationId()).isEqualTo(parent);
        assertThat(loaded.roundNumber()).isOne();
        assertThat(loaded.revision()).isZero();
        assertThat(loaded.status()).isEqualTo(InterviewStatus.SCHEDULED);
        assertThat(loaded.slot()).isEqualTo(SLOT);
        assertThat(loaded.mode()).isEqualTo(InterviewMode.ONLINE);
        assertThat(loaded.roundLabel()).isEqualTo("Technical round");
        assertThat(loaded.meetingUrl()).isEqualTo("https://meet.example.invalid/room");
        assertThat(loaded.venue()).isNull();
        assertThat(loaded.phoneInstructions()).isNull();
        assertThat(loaded.createdAt()).isEqualTo(NOW);
        assertThat(loaded.updatedAt()).isEqualTo(NOW);
        assertThat(loaded.finishedAt()).isNull();
        assertThat(interviews.find(UUID.randomUUID(), invite.id())).isEmpty();
        assertThat(events.history(UUID.randomUUID(), invite.id())).isEmpty();

        // Prepare a later revision directly: commands and authorization belong to 5.2.
        em.clear();
        db.update("""
                UPDATE app.interviews SET status='ACCEPTED',revision=1,updated_at=created_at+interval '1 minute'
                WHERE id=?
                """, invite.id());
        events.append(new InterviewEvent(new InterviewEvent.Key(invite.id(), 1), Kind.ACCEPTED, ActorRole.APPLICANT,
                InterviewStatus.SCHEDULED, InterviewStatus.ACCEPTED, NOW.plusSeconds(60), null));
        em.flush();
        em.clear();
        var history = events.history(parent, invite.id());
        assertThat(history).extracting(event -> event.id().sequence()).containsExactly(0L, 1L);
        assertThat(history.getFirst().slot()).isEqualTo(SLOT);
        assertThat(history.getFirst().fromStatus()).isNull();
        assertThat(history.getFirst().actorRole()).isEqualTo(ActorRole.RECRUITER);
        assertThat(history.getLast().slot()).isNull();
        assertThat(history.getLast().kind()).isEqualTo(Kind.ACCEPTED);
        assertThat(history.getLast().occurredAt()).isEqualTo(NOW.plusSeconds(60));
        var accepted = interviews.find(parent, invite.id()).orElseThrow();
        assertThat(accepted.revision()).isEqualTo(history.getLast().id().sequence());
        assertThat(accepted.status()).isEqualTo(history.getLast().toStatus());
        assertThat(accepted.awaitingOutcome(SLOT.endsAt().minusSeconds(1))).isFalse();
        assertThat(accepted.awaitingOutcome(SLOT.endsAt())).isTrue();
    }

    @Test
    void acceptedRoundAlsoBlocksAnotherRoundOnTheSameApplication() {
        var parent = InterviewFixture.submission(db);
        var invite = new Interview(parent, 1, SLOT, InterviewMode.PHONE, null, "Call the panel", NOW);
        interviews.insert(invite);
        em.flush();
        db.update("UPDATE app.interviews SET status='ACCEPTED',revision=1 WHERE id=?", invite.id());
        var second = new Interview(parent, 2, SLOT, InterviewMode.IN_PERSON, null, "Main office", NOW);
        assertThatThrownBy(() -> {
            interviews.insert(second);
            em.flush();
        }).hasRootCauseInstanceOf(org.postgresql.util.PSQLException.class)
                .hasStackTraceContaining("interview_one_open_round");
    }

    private Interview scheduledRound() {
        var invite = new Interview(InterviewFixture.submission(db), 1, SLOT, InterviewMode.IN_PERSON, null, "Room A", NOW);
        interviews.insert(invite);
        events.append(InterviewEvent.invitation(invite));
        em.flush();
        em.clear();
        return invite;
    }

    // Keep each expected PostgreSQL rejection from aborting the rest of the test transaction.
    private void rejects(String state, String sql, Object... params) throws SQLException {
        var source = db.getDataSource();
        var connection = DataSourceUtils.getConnection(source);
        var point = connection.setSavepoint();
        try {
            assertThatThrownBy(() -> db.update(sql, params)).rootCause().isInstanceOfSatisfying(
                    SQLException.class, error -> assertThat(error.getSQLState()).isEqualTo(state));
        } finally {
            connection.rollback(point);
            connection.releaseSavepoint(point);
            DataSourceUtils.releaseConnection(connection, source);
        }
    }

    @Test
    void databaseRejectsInvalidSlotsContactsProposalsAndOrphans() throws SQLException {
        var id = scheduledRound().id();
        rejects("23503", "UPDATE app.interviews SET application_id=? WHERE id=?", UUID.randomUUID(), id);
        rejects("23514", "UPDATE app.interviews SET round_number=0 WHERE id=?", id);
        rejects("23514", "UPDATE app.interviews SET revision=-1 WHERE id=?", id);
        rejects("23514", "UPDATE app.interviews SET status='SHORTLISTED' WHERE id=?", id);
        rejects("23514", "UPDATE app.interviews SET starts_at=starts_at+interval '1 second' WHERE id=?", id);
        rejects("23514", "UPDATE app.interviews SET ends_at=starts_at+interval '20 minutes' WHERE id=?", id);
        rejects("23514", "UPDATE app.interviews SET ends_at=starts_at+interval '195 minutes' WHERE id=?", id);
        rejects("23514", "UPDATE app.interviews SET updated_at=created_at-interval '1 second' WHERE id=?", id);
        rejects("23514", "UPDATE app.interviews SET mode='PHONE' WHERE id=?", id);
        rejects("23514", "UPDATE app.interviews SET venue=NULL WHERE id=?", id);
        rejects("23514", "UPDATE app.interviews SET phone_instructions='Call' WHERE id=?", id);
        rejects("23514", "UPDATE app.interviews SET proposed_zone='UTC',revision=1 WHERE id=?", id);
        rejects("23514", "UPDATE app.interviews SET proposed_start=starts_at,proposed_zone='UTC',revision=1 WHERE id=?", id);
        rejects("23514", "UPDATE app.interviews SET status='CANCELLED',finished_at=updated_at,revision=1 WHERE id=?", id);
    }

    @Test
    void finalizedRoundReleasesOpenIndexButKeepsItsNumberAndClearsPrivateFields() throws SQLException {
        var first = scheduledRound();
        db.update("""
                UPDATE app.interviews SET proposed_start=starts_at+interval '1 day', proposed_zone='UTC',
                    revision=1,updated_at=created_at+interval '1 minute' WHERE id=?
                """, first.id());
        events.append(new InterviewEvent(new InterviewEvent.Key(first.id(), 1), Kind.RESCHEDULE_REQUESTED,
                ActorRole.APPLICANT, InterviewStatus.SCHEDULED, InterviewStatus.SCHEDULED, NOW.plusSeconds(60), null));
        em.flush();
        var pending = interviews.find(first.applicationId(), first.id()).orElseThrow();
        assertThat(pending.proposedStart()).isEqualTo(SLOT.startsAt().plusSeconds(86400));
        assertThat(pending.proposedZone()).isEqualTo("UTC");
        assertThat(pending.slot()).isEqualTo(SLOT);
        em.clear();
        rejects("23514", """
                UPDATE app.interviews SET status='CANCELLED',venue=NULL,revision=2,finished_at=updated_at WHERE id=?
                """, first.id());
        db.update("""
                UPDATE app.interviews SET status='CANCELLED',venue=NULL,revision=2,proposed_start=NULL,proposed_zone=NULL,
                    updated_at=created_at+interval '2 minutes',finished_at=created_at+interval '2 minutes' WHERE id=?
                """, first.id());
        events.append(new InterviewEvent(new InterviewEvent.Key(first.id(), 2), Kind.CANCELLED, ActorRole.RECRUITER,
                InterviewStatus.SCHEDULED, InterviewStatus.CANCELLED, NOW.plusSeconds(120), null));
        em.flush();
        var closed = interviews.find(first.applicationId(), first.id()).orElseThrow();
        assertThat(closed.venue()).isNull();
        assertThat(closed.proposedStart()).isNull();
        assertThat(closed.finishedAt()).isEqualTo(NOW.plusSeconds(120));
        var second = new Interview(first.applicationId(), 2, SLOT, InterviewMode.PHONE, null, "Call panel", NOW.plusSeconds(180));
        interviews.insert(second);
        events.append(InterviewEvent.invitation(second));
        em.flush();
        rejects("23505", "UPDATE app.interviews SET round_number=1 WHERE id=?", second.id());
        assertThat(events.history(first.applicationId(), first.id())).hasSize(3);
        assertThat(events.history(first.applicationId(), second.id())).hasSize(1);
    }

    @Test
    void eventHistoryRejectsRewritesInvalidRolesTransitionsAndPrivateDataColumns() throws SQLException {
        var id = scheduledRound().id();
        rejects("23514", "UPDATE app.interview_events SET occurred_at=now() WHERE interview_id=?", id);
        rejects("23514", "DELETE FROM app.interview_events WHERE interview_id=?", id);
        rejects("23505", "INSERT INTO app.interview_events SELECT * FROM app.interview_events WHERE interview_id=?", id);
        String append = """
                INSERT INTO app.interview_events(interview_id,sequence,kind,actor_role,from_status,to_status,occurred_at)
                VALUES (?,1,?,?,?,?,now())
                """;
        rejects("23503", append, UUID.randomUUID(), "ACCEPTED", "APPLICANT", "SCHEDULED", "ACCEPTED");
        rejects("23514", append, id, "ACCEPTED", "RECRUITER", "SCHEDULED", "ACCEPTED");
        rejects("23514", append, id, "COMPLETED", "RECRUITER", "SCHEDULED", "COMPLETED");
        rejects("23514", append, id, "EXPIRED", "SYSTEM", null, "EXPIRED");
        rejects("23514", append, id, "RESCHEDULED", "RECRUITER", "SCHEDULED", "SCHEDULED");
        assertThat(db.queryForList("""
                SELECT column_name FROM information_schema.columns
                WHERE table_schema='app' AND table_name='interview_events'
                """, String.class)).containsExactlyInAnyOrder("interview_id", "sequence", "kind", "actor_role",
                        "from_status", "to_status", "occurred_at", "starts_at", "ends_at", "zone_id");
    }
}
