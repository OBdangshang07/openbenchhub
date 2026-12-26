package io.openbenchhub.submission;

import jakarta.persistence.LockModeType;
import java.util.*;
import org.springframework.data.domain.*;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;

public interface Submissions extends JpaRepository<Submission, String> {
    Optional<Submission> findByOwnerIdAndIdempotencyKey(String ownerId, String key);
    Page<Submission> findByVersionIdAndStatus(String versionId, String status, Pageable page);
    List<Submission> findByVersionIdAndStatusOrderByCreatedAtAsc(String versionId, String status);
    org.springframework.data.domain.Page<Submission> findByOwnerId(String ownerId, org.springframework.data.domain.Pageable page);
    Page<Submission> findByOwnerIdAndStatusNot(String ownerId, String status, Pageable page);
    List<Submission> findByOwnerIdOrderByCreatedAtDesc(String ownerId);
    List<Submission> findByAssetIdAndStatus(String assetId, String status);
    @Lock(LockModeType.PESSIMISTIC_WRITE) @Query("select s from Submission s where s.id = :id")
    Optional<Submission> lock(@Param("id") String id);
}
