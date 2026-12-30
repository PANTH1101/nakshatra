package com.nakshatra.interview.repository;

import com.nakshatra.interview.entity.Interview;
import jakarta.persistence.EntityManager;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Repository;

/** The caller supplies an already scoped application and owns the transaction. */
@Repository
public class InterviewRepository {
    private final EntityManager em;

    public InterviewRepository(EntityManager em) {
        this.em = em;
    }

    public void insert(Interview interview) {
        em.persist(interview);
    }

    public Optional<Interview> find(UUID applicationId, UUID interviewId) {
        return em.createQuery("""
                SELECT i FROM Interview i WHERE i.applicationId = :application AND i.id = :id
                """, Interview.class)
                .setParameter("application", applicationId)
                .setParameter("id", interviewId)
                .getResultList().stream().findFirst();
    }

    public Optional<Interview> lockOpen(UUID application) {
        return em.createQuery("""
                SELECT i FROM Interview i WHERE i.applicationId=:application AND i.status IN (:states)
                """, Interview.class).setParameter("application", application)
                .setParameter("states", java.util.List.of(
                        com.nakshatra.interview.entity.InterviewStatus.SCHEDULED,
                        com.nakshatra.interview.entity.InterviewStatus.ACCEPTED))
                .setLockMode(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
                .getResultList().stream().findFirst();
    }

    public Interview lock(UUID application, UUID id) {
        var current = find(application, id).orElseThrow(com.nakshatra.application.service.InterviewAccess::missing);
        em.refresh(current, jakarta.persistence.LockModeType.PESSIMISTIC_WRITE);
        return current;
    }

    public void flush() {
        em.flush();
    }
}
