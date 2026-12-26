package io.openbenchhub.submission;

import io.openbenchhub.common.BaseEntity;
import jakarta.persistence.*;

@Entity @Table(name = "submissions")
public class Submission extends BaseEntity {
    @Column(length = 36, nullable = false) public String versionId;
    @Column(length = 36, nullable = false) public String ownerId;
    @Column(length = 24, nullable = false) public String status = "DRAFT";
    @Column(length = 80, nullable = false) public String idempotencyKey;
    @Column(length = 64, nullable = false) public String requestHash;
    @Column(length = 64) public String contentHash;
    @org.hibernate.annotations.JdbcTypeCode(org.hibernate.type.SqlTypes.JSON) @Column(columnDefinition = "json", nullable = false) public String runConfigJson;
    @Column(length = 24, nullable = false) public String provenance = "SELF_REPORTED";
    @Column(length = 24, nullable = false) public String leaderboardEligibility = "COMMUNITY_ONLY";
    @Lob @Column(columnDefinition = "longtext") public String textContent;
    @Column(length = 36) public String assetId;
    @Column(length = 180) public String previewEntrypoint;
    public java.time.Instant sealedAt;
    @Column(length = 2000, nullable = false) public String moderationNote = "";
    @Column(nullable = false) public boolean ownerHidden;
    @Column(nullable = false) public boolean modelAssociationEnabled = true;
    @Version @Column(nullable = false) public long revision;
}
