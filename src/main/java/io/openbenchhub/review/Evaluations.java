package io.openbenchhub.review;

import java.util.*;
import org.springframework.data.jpa.repository.JpaRepository;

public interface Evaluations extends JpaRepository<Evaluation, String> {
    boolean existsBySupersedesId(String id);
    List<Evaluation> findBySubmissionIdOrderByCreatedAtAsc(String submissionId);
    boolean existsBySubmissionIdAndEvaluatorIdAndMethodAndRubricHash(String submissionId, String evaluatorId, String method, String rubricHash);
}
