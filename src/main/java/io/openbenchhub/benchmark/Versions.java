package io.openbenchhub.benchmark;

import jakarta.persistence.LockModeType;
import java.util.*;
import org.springframework.data.domain.*;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;

public interface Versions extends JpaRepository<BenchmarkVersion, String> {
    @Query("select v from BenchmarkVersion v, Benchmark b where v.benchmarkId=b.id and b.ownerId=:owner")
    Page<BenchmarkVersion> owned(@Param("owner") String owner, Pageable page);
    Optional<BenchmarkVersion> findByBenchmarkIdAndNumber(String benchmarkId, String number);
    List<BenchmarkVersion> findByBenchmarkIdOrderByCreatedAtDesc(String benchmarkId);
    List<BenchmarkVersion> findByStatusOrderByCreatedAtAsc(String status);
    @Lock(LockModeType.PESSIMISTIC_WRITE) @Query("select v from BenchmarkVersion v where v.id = :id")
    Optional<BenchmarkVersion> lock(@Param("id") String id);
    @Query("select v from BenchmarkVersion v, Benchmark b where v.benchmarkId = b.id and b.active = true and v.status = 'PUBLISHED' and (:category is null or v.category = :category) and (:tag is null or function('JSON_CONTAINS',function('JSON_EXTRACT',v.specJson,'$.tags'),function('JSON_QUOTE',:tag))=1) and (:q = '' or lower(v.title) like lower(concat('%', :q, '%')) or b.slug like concat('%', :q, '%')) and not exists (select newer.id from BenchmarkVersion newer where newer.benchmarkId = b.id and newer.status = 'PUBLISHED' and newer.publishedAt > v.publishedAt)")
    Page<BenchmarkVersion> catalog(@Param("category") String category, @Param("q") String q, @Param("tag") String tag, Pageable page);
}
