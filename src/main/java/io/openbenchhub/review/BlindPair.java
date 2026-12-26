package io.openbenchhub.review;

import io.openbenchhub.common.BaseEntity;
import jakarta.persistence.*;

@Entity @Table(name = "blind_pairs")
public class BlindPair extends BaseEntity {
    @Column(length = 36, nullable = false) public String userId;
    @Column(length = 36, nullable = false) public String versionId;
    @Column(length = 36, nullable = false) public String leftId;
    @Column(length = 36, nullable = false) public String rightId;
    @Column(length = 73, nullable = false) public String pairKey;
    @Column(nullable = false) public java.time.Instant expiresAt;
    @Column(length = 24) public String choice;
    public java.time.Instant votedAt;
    @Column(nullable = false) public boolean rankingEligible = true;
    @Column(length = 36) public String roundId;
    public Integer roundPosition;
    @Version @Column(nullable = false) public long revision;
}
