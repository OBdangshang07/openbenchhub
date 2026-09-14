package io.openbenchhub.benchmark;

import io.openbenchhub.common.BaseEntity;
import jakarta.persistence.*;

@Entity @Table(name = "benchmarks")
public class Benchmark extends BaseEntity {
    @Column(length = 36, nullable = false) public String ownerId;
    @Column(length = 80, nullable = false, unique = true) public String slug;
    @Column(nullable = false) public boolean active = true;
}
