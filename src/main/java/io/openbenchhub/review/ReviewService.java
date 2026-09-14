package io.openbenchhub.review;

import io.openbenchhub.auth.Actor;
import io.openbenchhub.benchmark.*;
import io.openbenchhub.common.*;
import io.openbenchhub.submission.*;
import io.openbenchhub.storage.Assets;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.*;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import io.swagger.v3.oas.annotations.media.Schema;

@Service
public class ReviewService {
    private final Db db;
    private final BlindPairs pairs; private final Submissions submissions; private final SubmissionService submissionService;
    private final BenchmarkService benchmarks; private final Evaluations evaluations; private final Assets assets;
    private final Json json; private final Audit audit; private final String previewBase; private final SecureRandom random = new SecureRandom();
    public ReviewService(BlindPairs pairs, Submissions submissions, SubmissionService submissionService, BenchmarkService benchmarks,
        Evaluations evaluations, Assets assets, Json json, Audit audit, Db db, @Value("${app.preview-base-url}") String previewBase) {
        this.db=db; this.pairs = pairs; this.submissions = submissions; this.submissionService = submissionService; this.benchmarks = benchmarks;
        this.evaluations = evaluations; this.assets = assets; this.json = json; this.audit = audit; this.previewBase = previewBase.replaceAll("/+$", "");
    }
    public enum Choice { LEFT, RIGHT, TIE, ABSTAIN }
    public record VoteInput(@NotNull Choice choice) {}
    public record BlindArtifact(@Schema(nullable = true) String textContent, @Schema(nullable = true) String previewUrl, boolean downloadableFileOnly) {}
    public record PairView(String id, String versionId, Instant expiresAt, BlindArtifact left, BlindArtifact right, String provenanceNotice) {}
    public record VoteView(String pairId, Choice choice, Instant votedAt, String leftSubmissionId, String rightSubmissionId) {}
    public record Rating(@NotNull @DecimalMin("0") @DecimalMax("100") BigDecimal score, @NotBlank @Size(max = 3000) String evidence) {}
    public enum ReviewStatus { COMPLETED, UNVERIFIABLE }
    public record RubricInput(@NotNull ReviewStatus status, @NotNull @Size(max = 20) Map<String, @Valid Rating> ratings,
        @NotBlank @Size(max = 4000) String note) {}
    public record EvaluationView(String id, String method, String rubricHash, String status, @Schema(nullable = true) BigDecimal score,
        com.fasterxml.jackson.databind.JsonNode details, Instant createdAt, @Schema(nullable=true) String supersedesId, boolean current) {}
    public record ArtifactCount(String submissionId, int wins, int losses, int ties, int abstentions) {}
    public record Statistics(String versionId, String interpretation, int completedVotes, int uniqueVoters, List<ArtifactCount> artifacts) {}

    @Transactional public PairView issue(Actor actor, String versionId) {
        var version = benchmarks.published(versionId); var spec = benchmarks.spec(version);
        if (spec.evaluation().mode() != BenchmarkSpec.EvaluationMode.HUMAN_PAIRWISE) throw ApiException.bad("This benchmark does not use pairwise evaluation");
        if (spec.output().kind() == BenchmarkSpec.OutputKind.FILES) throw ApiException.bad("Blind evaluation currently supports text and static sites");
        var previous = pairs.findByUserIdAndVersionId(actor.id(), versionId);
        for (var pair : previous) if (pair.choice == null && pair.expiresAt.isAfter(Instant.now()) && visible(pair)) return pairView(pair);
        var candidates = submissions.findByVersionIdAndStatusOrderByCreatedAtAsc(versionId, "SEALED").stream()
            .filter(s -> !s.ownerId.equals(actor.id()) && comparable(s, spec)).toList();
        if (candidates.size() < 2) throw new ApiException(HttpStatus.CONFLICT, "INSUFFICIENT_COMPARABLE_SUBMISSIONS", "At least two comparable submissions by other users are required");
        var shuffled = new ArrayList<>(candidates); Collections.shuffle(shuffled, random);
        Map<String, BlindPair> previousByKey = new HashMap<>(); previous.forEach(p -> previousByKey.put(p.pairKey, p));
        for (int i = 0; i < shuffled.size(); i++) for (int j = i + 1; j < shuffled.size(); j++) {
            var left = shuffled.get(i); var right = shuffled.get(j);
            if (left.ownerId.equals(right.ownerId)) continue;
            if (json.read(left.runConfigJson, RunConfig.class).attempts() != json.read(right.runConfigJson, RunConfig.class).attempts()) continue;
            String key = left.id.compareTo(right.id) < 0 ? left.id + ":" + right.id : right.id + ":" + left.id;
            var old = previousByKey.get(key); if (old != null && old.choice != null) continue;
            var pair = old == null ? new BlindPair() : old;
            pair.userId = actor.id(); pair.versionId = versionId; pair.leftId = left.id; pair.rightId = right.id; pair.pairKey = key;
            pair.expiresAt = Instant.now().plus(30, ChronoUnit.MINUTES); pairs.saveAndFlush(pair); return pairView(pair);
        }
        throw new ApiException(HttpStatus.CONFLICT, "NO_NEW_PAIRS", "No unvoted comparable pair is available");
    }
    public PairView detail(Actor actor, String id) { var pair = ownedPair(actor, id); requireActive(pair); return pairView(pair); }
    @Transactional public VoteView vote(Actor actor, String id, Choice choice) {
        var pair = pairs.lock(id).orElseThrow(ApiException::missing);
        if (!pair.userId.equals(actor.id())) throw ApiException.forbidden();
        if (pair.choice != null) {
            if (!pair.choice.equals(choice.name())) throw ApiException.conflict("Vote is already sealed");
            return voteView(pair);
        }
        requireActive(pair);
        pair.choice = choice.name(); pair.votedAt = Instant.now(); pairs.saveAndFlush(pair);
        audit.record(actor.id(), "PAIR_VOTED", id, pair.choice); return voteView(pair);
    }
    public Submission previewSubmission(String pairId, String slot) {
        var pair = pairs.findById(pairId).orElseThrow(ApiException::missing); requireActive(pair);
        if (!Set.of("left", "right").contains(slot)) throw ApiException.missing();
        return submissionService.publicSubmission(slot.equals("left") ? pair.leftId : pair.rightId);
    }
    @Transactional public EvaluationView rubric(Actor actor, String submissionId, RubricInput input) { return rubricRecord(actor,submissionId,input,null); }
    @Transactional public EvaluationView correction(Actor actor,String evaluationId,RubricInput input) {
        var prior=evaluations.findById(evaluationId).orElseThrow(ApiException::missing);
        if(!prior.evaluatorId.equals(actor.id()) || !prior.method.equals("HUMAN_RUBRIC_V1")) throw ApiException.forbidden();
        if(evaluations.existsBySupersedesId(evaluationId)) throw ApiException.conflict("Review already superseded");
        return rubricRecord(actor,prior.submissionId,input,prior);
    }
    private EvaluationView rubricRecord(Actor actor,String submissionId,RubricInput input,Evaluation prior) {
        var submission = submissionService.publicSubmission(submissionId);
        ResearchController.authorizeReviewer(db,actor,submissionId,submission.ownerId);
        if (submission.ownerId.equals(actor.id())) throw ApiException.forbidden();
        var version = benchmarks.published(submission.versionId); var spec = benchmarks.spec(version);
        if (spec.evaluation().mode() != BenchmarkSpec.EvaluationMode.HUMAN_RUBRIC) throw ApiException.bad("This benchmark does not use human rubric evaluation");
        String hash = Json.hash(json.canonical(spec.evaluation())); String method = "HUMAN_RUBRIC_V1";
        if (prior == null && evaluations.existsBySubmissionIdAndEvaluatorIdAndMethodAndRubricHash(submissionId, actor.id(), method, hash))
            throw ApiException.conflict("This reviewer has already submitted a review for this rubric");
        BigDecimal score = null;
        if (input.status == ReviewStatus.COMPLETED) {
            Set<String> expected = new HashSet<>(spec.evaluation().criteria().stream().map(BenchmarkSpec.Criterion::id).toList());
            if (!input.ratings.keySet().equals(expected)) throw ApiException.bad("Ratings must cover exactly the published rubric criteria");
            score = spec.evaluation().criteria().stream().map(c -> c.weight().multiply(input.ratings.get(c.id()).score))
                .reduce(BigDecimal.ZERO, BigDecimal::add).divide(new BigDecimal("100"), 4, RoundingMode.HALF_UP);
        } else if (!input.ratings.isEmpty()) throw ApiException.bad("UNVERIFIABLE reviews must leave ratings empty");
        var evaluation = new Evaluation(); evaluation.submissionId = submission.id; evaluation.versionId = version.id;
        evaluation.evaluatorId = actor.id(); evaluation.method = method; evaluation.rubricHash = hash; evaluation.status = input.status.name();
        evaluation.supersedesId=prior==null?null:prior.id; evaluation.reviewRound=prior==null?0:prior.reviewRound+1;
        evaluation.score = score; evaluation.detailsJson = json.write(input); evaluations.saveAndFlush(evaluation);
        db.jdbc.update("update review_assignments set status='COMPLETED' where submission_id=? and reviewer_id=? and status='ASSIGNED'",submissionId,actor.id());
        audit.record(actor.id(), "RUBRIC_REVIEW_RECORDED", submission.id, evaluation.id); return evaluationView(evaluation);
    }
    public List<EvaluationView> evaluations(String id, Actor actor) {
        submissionService.readable(id, actor); return evaluations.findBySubmissionIdOrderByCreatedAtAsc(id).stream().map(this::evaluationView).toList();
    }
    public Statistics statistics(String versionId) {
        benchmarks.published(versionId); var available = submissions.findByVersionIdAndStatusOrderByCreatedAtAsc(versionId, "SEALED");
        var counts = new LinkedHashMap<String, int[]>(); available.forEach(s -> counts.put(s.id, new int[4]));
        Set<String> voters = new HashSet<>(); int completed = 0;
        for (var pair : pairs.findByVersionIdAndChoiceIsNotNull(versionId)) {
            if (!counts.containsKey(pair.leftId) || !counts.containsKey(pair.rightId)) continue;
            int[] left = counts.get(pair.leftId), right = counts.get(pair.rightId);
            switch (Choice.valueOf(pair.choice)) {
                case LEFT -> { left[0]++; right[1]++; }
                case RIGHT -> { right[0]++; left[1]++; }
                case TIE -> { left[2]++; right[2]++; }
                case ABSTAIN -> { left[3]++; right[3]++; }
            }
            voters.add(pair.userId); completed++;
        }
        return new Statistics(versionId, "DESCRIPTIVE_COMMUNITY_COUNTS_ONLY; not a model ranking or an estimate from independent model runs", completed, voters.size(),
            counts.entrySet().stream().map(e -> new ArtifactCount(e.getKey(), e.getValue()[0], e.getValue()[1], e.getValue()[2], e.getValue()[3])).toList());
    }
    private boolean comparable(Submission s, BenchmarkSpec spec) {
        var run = json.read(s.runConfigJson, RunConfig.class);
        return !run.humanEdited() && run.attempts() <= spec.limits().maxAttempts() && run.totalTokens() <= spec.limits().maxTokens()
            && run.durationSeconds() <= spec.limits().maxSeconds() && (!run.networkUsed() || spec.permissions().network());
    }
    private boolean visible(BlindPair pair) {
        return submissions.findById(pair.leftId).filter(s -> s.status.equals("SEALED")).isPresent()
            && submissions.findById(pair.rightId).filter(s -> s.status.equals("SEALED")).isPresent();
    }
    private BlindPair ownedPair(Actor actor, String id) {
        var pair = pairs.findById(id).orElseThrow(ApiException::missing);
        if (!pair.userId.equals(actor.id())) throw ApiException.forbidden(); return pair;
    }
    private void requireActive(BlindPair pair) {
        if (pair.expiresAt.isBefore(Instant.now())) throw new ApiException(HttpStatus.GONE, "PAIR_EXPIRED", "Pair has expired");
        benchmarks.published(pair.versionId); if (!visible(pair)) throw ApiException.missing();
    }
    private PairView pairView(BlindPair pair) {
        return new PairView(pair.id, pair.versionId, pair.expiresAt, artifact(pair, "left", pair.leftId), artifact(pair, "right", pair.rightId),
            "SELF_REPORTED community artifacts. Model names and uploader metadata are withheld; content itself may reveal identity.");
    }
    private BlindArtifact artifact(BlindPair pair, String slot, String id) {
        var submission = submissions.findById(id).orElseThrow();
        boolean site = submission.assetId != null && assets.findById(submission.assetId).orElseThrow().staticSite;
        return new BlindArtifact(submission.textContent, site ? previewBase + "/pairs/" + pair.id + "/" + slot + "/index.html" : null, submission.assetId != null && !site);
    }
    private VoteView voteView(BlindPair pair) { return new VoteView(pair.id, Choice.valueOf(pair.choice), pair.votedAt, pair.leftId, pair.rightId); }
    private EvaluationView evaluationView(Evaluation e) { return new EvaluationView(e.id, e.method, e.rubricHash, e.status, e.score, json.tree(e.detailsJson), e.createdAt, e.supersedesId, !evaluations.existsBySupersedesId(e.id)); }
}
