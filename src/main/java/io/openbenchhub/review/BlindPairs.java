package io.openbenchhub.review;

import jakarta.persistence.LockModeType;
import java.util.*;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;

public interface BlindPairs extends JpaRepository<BlindPair, String> {
    List<BlindPair> findByUserIdAndVersionId(String userId, String versionId);
    List<BlindPair> findByVersionIdAndChoiceIsNotNull(String versionId);
    @Query("select p from BlindPair p, UserAccount u where p.userId=u.id and u.disabled=false and u.votesExcluded=false and p.versionId=:versionId and p.choice is not null")
    List<BlindPair> activeVoterStatistics(@Param("versionId") String versionId);
    List<BlindPair> findByRoundIdOrderByRoundPositionAsc(String roundId);
    @Lock(LockModeType.PESSIMISTIC_WRITE) @Query("select p from BlindPair p where p.id = :id")
    Optional<BlindPair> lock(@Param("id") String id);
}
