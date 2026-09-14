package io.openbenchhub.review;

import io.openbenchhub.common.BaseEntity;
import jakarta.persistence.*;

@Entity @Table(name = "evaluations")
public class Evaluation extends BaseEntity {
    @Column(length = 36) public String supersedesId;
    @Column(nullable = false) public int reviewRound;
    @Column(length = 36, nullable = false) public String submissionId;
    @Column(length = 36, nullable = false) public String versionId;
    @Column(length = 36, nullable = false) public String evaluatorId;
    @Column(length = 32, nullable = false) public String method;
    @Column(length = 64, nullable = false) public String rubricHash;
    @Column(length = 24, nullable = false) public String status;
    @Column(precision = 10, scale = 4) public java.math.BigDecimal score;
    @org.hibernate.annotations.JdbcTypeCode(org.hibernate.type.SqlTypes.JSON) @Column(columnDefinition = "json", nullable = false) public String detailsJson;
}
