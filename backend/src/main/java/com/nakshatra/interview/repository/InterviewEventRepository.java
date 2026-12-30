package com.nakshatra.interview.repository;

import com.nakshatra.interview.entity.InterviewEvent;
import jakarta.persistence.EntityManager;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Repository;

@Repository
public class InterviewEventRepository {
    private final EntityManager em;

    public InterviewEventRepository(EntityManager em) {
        this.em = em;
    }

    public void append(InterviewEvent event) {
        em.persist(event);
    }

    public List<InterviewEvent> history(UUID applicationId, UUID interviewId) {
        return em.createQuery("""
                SELECT e FROM InterviewEvent e JOIN Interview i ON i.id = e.id.interviewId
                WHERE i.applicationId = :application AND i.id = :id ORDER BY e.id.sequence
                """, InterviewEvent.class)
                .setParameter("application", applicationId)
                .setParameter("id", interviewId)
                .getResultList();
    }
}
