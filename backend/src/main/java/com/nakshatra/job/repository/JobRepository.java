package com.nakshatra.job.repository;

import com.nakshatra.job.dto.JobQuery;
import com.nakshatra.job.entity.Job;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.persistence.Query;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.hibernate.Session;
import org.springframework.stereotype.Repository;

@Repository
public class JobRepository {
    private static final String SOURCE = " FROM app.jobs WHERE ";
    private static final String PUBLIC = """
            status = 'PUBLISHED' AND (application_deadline IS NULL OR application_deadline > %s)
            """;
    private static final String PUBLIC_AT_TRANSACTION_START = PUBLIC.formatted("transaction_timestamp()");
    private static final String PUBLIC_AT_EXPLICIT_TIME = PUBLIC.formatted(":asOf");
    private static final String SEARCH = "websearch_to_tsquery('pg_catalog.simple'::regconfig, :keyword)";
    private final EntityManager entityManager;

    public JobRepository(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    public OffsetDateTime databaseTime() {
        return entityManager.unwrap(Session.class).createNativeQuery("SELECT clock_timestamp()", OffsetDateTime.class)
                .getSingleResult().withOffsetSameInstant(ZoneOffset.UTC);
    }

    public boolean hasSearchTerms(String keyword) {
        return entityManager.unwrap(Session.class)
                .createNativeQuery("SELECT numnode(" + SEARCH + ") > 0", Boolean.class)
                .setParameter("keyword", keyword).getSingleResult();
    }

    public boolean hasDistinctSkillKeys(List<String> skills) {
        return entityManager.unwrap(Session.class).doReturningWork(connection -> {
            var values = connection.createArrayOf("text", skills.toArray(String[]::new));
            try (var statement = connection.prepareStatement("SELECT cardinality(app.job_skill_keys(?)) = ?")) {
                statement.setArray(1, values);
                statement.setInt(2, skills.size());
                try (var result = statement.executeQuery()) {
                    result.next();
                    return result.getBoolean(1);
                }
            } finally {
                values.free();
            }
        });
    }

    public Optional<Job> findOwned(UUID recruiter, UUID id, boolean lock) {
        return entityManager.createQuery("FROM Job WHERE id = :id AND recruiterId = :recruiter", Job.class)
                .setParameter("id", id).setParameter("recruiter", recruiter)
                .setLockMode(lock ? LockModeType.PESSIMISTIC_WRITE : LockModeType.NONE)
                .getResultList().stream().findFirst();
    }

    public Optional<Job> lockForSubmission(UUID id) {
        return Optional.ofNullable(entityManager.find(Job.class, id, LockModeType.PESSIMISTIC_WRITE));
    }

    public Optional<Job> findPublic(UUID id, OffsetDateTime asOf) {
        return entityManager.unwrap(Session.class)
                .createNativeQuery("SELECT *" + SOURCE + PUBLIC_AT_EXPLICIT_TIME + " AND id = :id", Job.class)
                .setParameter("id", id).setParameter("asOf", asOf)
                .getResultList().stream().findFirst();
    }

    public Optional<Job> findPublic(UUID id) {
        return entityManager.unwrap(Session.class)
                .createNativeQuery("SELECT *" + SOURCE + PUBLIC_AT_TRANSACTION_START + " AND id = :id", Job.class)
                .setParameter("id", id)
                .getResultList().stream().findFirst();
    }

    public void insert(Job job) { entityManager.persist(job); }
    public void delete(Job job) { entityManager.remove(job); }

    public Results owned(UUID recruiter, JobQuery.Owned query) {
        var filters = new Filters("recruiter_id = :recruiter", "recruiter", recruiter);
        filters.add(" AND status = :status", "status", query.status() == null ? null : query.status().name());
        return page(filters, " ORDER BY updated_at DESC, id DESC", query.pagination());
    }

    public Results discover(JobQuery.Discovery query) {
        var filters = new Filters(PUBLIC_AT_TRANSACTION_START);
        filters.add(" AND search_document @@ " + SEARCH, "keyword", query.keyword());
        filters.add(" AND employment_type = :employment", "employment",
                query.employmentType() == null ? null : query.employmentType().name());
        filters.add(" AND workplace_type = :workplace", "workplace",
                query.workplaceType() == null ? null : query.workplaceType().name());
        filters.add(" AND lower(location) = lower(:location)", "location", query.location());
        filters.add(" AND skill_keys @> CAST(ARRAY[lower(:skill)] AS text[])", "skill", query.skill());
        String order = query.order() == JobQuery.Order.oldest
                ? " ORDER BY published_at ASC, id ASC" : " ORDER BY published_at DESC, id DESC";
        return page(filters, order, query.pagination());
    }

    private Results page(Filters filters, String order, JobQuery.Pagination pagination) {
        String from = SOURCE + filters.predicate;
        var session = entityManager.unwrap(Session.class);
        var items = session.createNativeQuery("SELECT *" + from + order, Job.class);
        var count = session.createNativeQuery("SELECT count(*)" + from, Long.class);
        filters.bind(items);
        filters.bind(count);
        return new Results(items.setFirstResult(pagination.offset()).setMaxResults(pagination.size()).getResultList(),
                count.getSingleResult());
    }

    public record Results(List<Job> items, long total) {}

    private static final class Filters {
        private final StringBuilder predicate;
        private final Map<String, Object> parameters = new LinkedHashMap<>();

        Filters(String predicate) {
            this.predicate = new StringBuilder(predicate);
        }

        Filters(String predicate, String name, Object value) {
            this(predicate);
            parameters.put(name, value);
        }

        void add(String clause, String name, Object value) {
            if (value != null) {
                predicate.append(clause);
                parameters.put(name, value);
            }
        }

        void bind(Query query) {
            parameters.forEach(query::setParameter);
        }
    }
}
