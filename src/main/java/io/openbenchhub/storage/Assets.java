package io.openbenchhub.storage;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface Assets extends JpaRepository<Asset, String> {
    org.springframework.data.domain.Page<Asset> findByOwnerId(String ownerId,org.springframework.data.domain.Pageable page);
    long countByOwnerId(String ownerId);
    @Query(value = "select count(*) from benchmark_versions v join benchmarks b on b.id=v.benchmark_id where b.active=true and v.status='PUBLISHED' and JSON_CONTAINS(JSON_EXTRACT(v.spec_json,'$.resourceIds'),JSON_QUOTE(:assetId))", nativeQuery = true)
    long publicResourceReferences(@Param("assetId") String assetId);
    @Query(value = "select count(*) from submissions s join benchmark_versions v on v.id=s.version_id join benchmarks b on b.id=v.benchmark_id where s.asset_id=:assetId and s.status='SEALED' and v.status='PUBLISHED' and b.active=true", nativeQuery = true)
    long publicSubmissionReferences(@Param("assetId") String assetId);
}
