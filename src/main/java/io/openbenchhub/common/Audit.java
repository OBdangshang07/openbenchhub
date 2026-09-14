package io.openbenchhub.common;

import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class Audit {
    private final EntityManager em;
    public Audit(EntityManager em) { this.em = em; }
    @Transactional
    public void record(String actor, String action, String subject, String note) {
        var event = new AuditEvent(); event.actorId = actor; event.action = action;
        event.subjectId = subject; event.note = note == null ? "" : note; em.persist(event);
    }
}
