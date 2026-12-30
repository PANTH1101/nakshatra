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
}
