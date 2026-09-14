package io.openbenchhub.benchmark;

import io.openbenchhub.common.BaseEntity;
import jakarta.persistence.*;

@Entity @Table(name = "benchmark_versions")
public class BenchmarkVersion extends BaseEntity {
    @Column(length = 36, nullable = false) public String benchmarkId;
    @Column(length = 40, nullable = false) public String number;
    @Column(length = 24, nullable = false) public String status = "DRAFT";
    @Column(length = 160, nullable = false) public String title;
    @Column(length = 24, nullable = false) public String category;
    @Column(length = 24, nullable = false) public String kind;
    @org.hibernate.annotations.JdbcTypeCode(org.hibernate.type.SqlTypes.JSON) @Column(columnDefinition = "json", nullable = false) public String specJson;
    @Lob @Column(columnDefinition = "longtext") public String manifestJson;
    @Column(length = 64) public String manifestHash;
    @Lob @Column(columnDefinition = "longtext") public String answerKeyJson;
    @Column(length = 64) public String evaluatorHash;
    @Column(length = 2000, nullable = false) public String reviewNote = "";
    public java.time.Instant publishedAt;
    @Version @Column(nullable = false) public long revision;
}
