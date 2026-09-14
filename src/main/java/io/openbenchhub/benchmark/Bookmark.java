package io.openbenchhub.benchmark;

import io.openbenchhub.common.BaseEntity;
import jakarta.persistence.*;

@Entity @Table(name = "bookmarks")
public class Bookmark extends BaseEntity {
    @Column(length = 36, nullable = false) public String userId;
    @Column(length = 36, nullable = false) public String benchmarkId;
}
