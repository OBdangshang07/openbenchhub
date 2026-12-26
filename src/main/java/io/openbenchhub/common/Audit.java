package io.openbenchhub.common;

import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class Audit {
    private final EntityManager em; private final org.springframework.context.ApplicationEventPublisher publisher; private final Db db;
    public Audit(EntityManager em,org.springframework.context.ApplicationEventPublisher publisher,Db db) { this.em = em;this.publisher=publisher;this.db=db; }
    public record Recorded(String actor,String action,String subject) {}
    @Transactional
    public void record(String actor, String action, String subject, String note) {
        var event = new AuditEvent(); event.actorId = actor; event.action = action;
        event.subjectId = subject; event.note = note == null ? "" : note; em.persist(event);
        db.rankingsChanged();
        publisher.publishEvent(new Recorded(actor,action,subject));
    }
}
