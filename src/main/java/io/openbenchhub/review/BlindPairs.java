package io.openbenchhub.review;

import jakarta.persistence.LockModeType;
import java.util.*;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;

public interface BlindPairs extends JpaRepository<BlindPair, String> {
    List<BlindPair> findByUserIdAndVersionId(String userId, String versionId);
    List<BlindPair> findByVersionIdAndChoiceIsNotNull(String versionId);
    @Lock(LockModeType.PESSIMISTIC_WRITE) @Query("select p from BlindPair p where p.id = :id")
    Optional<BlindPair> lock(@Param("id") String id);
}
