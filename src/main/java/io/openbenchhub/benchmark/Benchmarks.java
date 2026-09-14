package io.openbenchhub.benchmark;

import java.util.*;
import org.springframework.data.jpa.repository.JpaRepository;

public interface Benchmarks extends JpaRepository<Benchmark, String> {
    Optional<Benchmark> findBySlug(String slug);
    List<Benchmark> findByOwnerIdOrderByCreatedAtDesc(String ownerId);
}
