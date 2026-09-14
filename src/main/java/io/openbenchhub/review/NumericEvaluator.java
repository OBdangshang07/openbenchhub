package io.openbenchhub.review;

import io.openbenchhub.benchmark.*;
import io.openbenchhub.common.Json;
import io.openbenchhub.submission.Submission;
import java.math.BigDecimal;
import java.util.Map;
import org.springframework.stereotype.Service;

/** Bounded scalar decimal evaluation. Never evaluates expressions or executes user code. */
@Service
public class NumericEvaluator {
    private final Evaluations evaluations; private final Json json;
    public NumericEvaluator(Evaluations evaluations, Json json) { this.evaluations = evaluations; this.json = json; }
    public void evaluate(Submission submission, BenchmarkVersion version) {
        String method = "NUMERIC_SCALAR_V1";
        if (evaluations.existsBySubmissionIdAndEvaluatorIdAndMethodAndRubricHash(submission.id, "system:numeric", method, version.evaluatorHash)) return;
        var key = json.read(json.tree(version.answerKeyJson).path("key").toString(), BenchmarkService.NumericKey.class);
        var result = new Evaluation(); result.submissionId = submission.id; result.versionId = version.id;
        result.evaluatorId = "system:numeric"; result.method = method; result.rubricHash = version.evaluatorHash;
        String text = submission.textContent.strip();
        boolean valid = text.matches("[+-]?(?:0|[1-9][0-9]{0,29})(?:\\.[0-9]{1,20})?");
        boolean accepted = false;
        if (valid) {
            BigDecimal actual = new BigDecimal(text);
            BigDecimal tolerance = key.absoluteTolerance().max(key.relativeTolerance().multiply(key.expected().abs()));
            accepted = actual.subtract(key.expected()).abs().compareTo(tolerance) <= 0;
        }
        result.status = valid ? "COMPLETED" : "INVALID_OUTPUT";
        result.score = accepted ? new BigDecimal("100") : BigDecimal.ZERO;
        result.detailsJson = json.write(Map.of("accepted", accepted,
            "reason", !valid ? "Expected a plain scalar decimal (up to 30 integer and 20 fractional digits)" : accepted ? "Answer satisfies the published tolerance" : "Answer does not satisfy the published tolerance",
            "scope", "Final answer only; reasoning and model provenance are not verified"));
        evaluations.save(result);
    }
}
