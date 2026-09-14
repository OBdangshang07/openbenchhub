package io.openbenchhub.common;

import jakarta.persistence.*;

@Entity @Table(name = "audit_events")
public class AuditEvent extends BaseEntity {
    @Column(length = 36, nullable = false) public String actorId;
    @Column(length = 80, nullable = false) public String action;
    @Column(length = 36, nullable = false) public String subjectId;
    @Column(length = 2000, nullable = false) public String note;
}
