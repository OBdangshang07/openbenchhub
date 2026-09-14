package io.openbenchhub.benchmark;

import java.util.*;
import org.springframework.data.jpa.repository.JpaRepository;

public interface Bookmarks extends JpaRepository<Bookmark, String> {
    Optional<Bookmark> findByUserIdAndBenchmarkId(String userId, String benchmarkId);
    List<Bookmark> findByUserIdOrderByCreatedAtDesc(String userId);
}
