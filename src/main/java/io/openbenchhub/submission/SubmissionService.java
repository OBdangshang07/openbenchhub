package io.openbenchhub.submission;

import io.openbenchhub.auth.Actor;
import io.openbenchhub.benchmark.*;
import io.openbenchhub.common.*;
import io.openbenchhub.review.*;
import io.openbenchhub.storage.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.Instant;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import io.swagger.v3.oas.annotations.media.Schema;

@Service
public class SubmissionService {
    private final io.openbenchhub.execution.GraderService graders; private final io.openbenchhub.execution.ExecutionService execution;
    private final Submissions submissions; private final BenchmarkService benchmarks; private final AssetService assets;
    private final LocalStorage storage; private final Json json; private final Audit audit; private final NumericEvaluator numeric;
    private final String previewBase;
    private final Versions versions; private final Assets assetRepository;
    public SubmissionService(Submissions submissions, BenchmarkService benchmarks, AssetService assets,
        LocalStorage storage, Json json, Audit audit, NumericEvaluator numeric, Versions versions, Assets assetRepository, io.openbenchhub.execution.GraderService graders, io.openbenchhub.execution.ExecutionService execution,
        @Value("${app.preview-base-url}") String previewBase) {
        this.graders=graders; this.execution=execution; this.submissions = submissions; this.benchmarks = benchmarks; this.assets = assets; this.storage = storage;
        this.json = json; this.audit = audit; this.numeric = numeric; this.previewBase = previewBase.replaceAll("/+$", "");
        this.versions = versions; this.assetRepository = assetRepository;
    }
    public record CreateInput(@NotBlank @Pattern(regexp = "[0-9a-f]{64}") String manifestHash,
        @NotNull @Valid RunConfig run, @Size(max = 200000) @Schema(nullable = true) String textContent,
        @Pattern(regexp = "[0-9a-f-]{36}") @Schema(nullable = true) String assetId) {}
    public record View(String id, String versionId, String status, String provenance, String leaderboardEligibility,
        String conditionStatus, RunConfig run, @Schema(nullable = true) String textContent, @Schema(nullable = true) AssetService.AssetView asset,
        @Schema(nullable = true) String contentHash, Instant createdAt, @Schema(nullable = true) Instant sealedAt,
        @Schema(nullable = true) String previewUrl, String evaluationStatus) {}
    @Transactional public View create(Actor actor, String versionId, String idempotencyKey, CreateInput input) {
        if (!idempotencyKey.matches("[A-Za-z0-9_-]{8,80}")) throw ApiException.bad("Idempotency-Key must be 8 to 80 ASCII letters, digits, underscores or hyphens");
        String requestHash = Json.hash(json.canonical(Map.of("versionId", versionId, "input", input)));
        var existing = submissions.findByOwnerIdAndIdempotencyKey(actor.id(), idempotencyKey);
        if (existing.isPresent()) {
            if (!existing.get().requestHash.equals(requestHash)) throw ApiException.conflict("Idempotency-Key was used for a different request");
            return view(existing.get(), true);
        }
        var version = benchmarks.published(versionId); var spec = benchmarks.spec(version);
        if (!version.manifestHash.equals(input.manifestHash)) throw ApiException.conflict("Manifest digest mismatch");
        if (spec.kind() == BenchmarkSpec.Kind.EXTERNAL_INDEX) throw ApiException.bad("External index entries do not accept local submissions");
        validateOutput(actor.id(), spec, input.textContent, input.assetId);
        var submission = new Submission(); submission.ownerId = actor.id(); submission.versionId = versionId;
        submission.idempotencyKey = idempotencyKey; submission.requestHash = requestHash;
        submission.runConfigJson = json.write(input.run); submission.textContent = input.textContent; submission.assetId = input.assetId;
        submissions.saveAndFlush(submission); audit.record(actor.id(), "SUBMISSION_CREATED", submission.id, "SELF_REPORTED"); return view(submission, true);
    }
    @Transactional public View seal(Actor actor, String id) {
        var submission = submissions.lock(id).orElseThrow(ApiException::missing); actor.requireOwner(submission.ownerId);
        if (submission.status.equals("SEALED")) return view(submission, true);
        if (!submission.status.equals("DRAFT")) throw ApiException.conflict("Only draft submissions can be sealed");
        var version = benchmarks.published(submission.versionId); var spec = benchmarks.spec(version);
        validateOutput(submission.ownerId, spec, submission.textContent, submission.assetId);
        var content = new LinkedHashMap<String, Object>(); content.put("versionId", version.id); content.put("manifestHash", version.manifestHash);
        content.put("textContent", submission.textContent); content.put("run", json.tree(submission.runConfigJson));
        content.put("assetSha256", submission.assetId == null ? null : assets.owned(submission.assetId, submission.ownerId, "SUBMISSION").sha256);
        submission.contentHash = Json.hash(json.canonical(content)); submission.sealedAt = Instant.now(); submission.status = "SEALED";
        if (spec.evaluation().mode() == BenchmarkSpec.EvaluationMode.NUMERIC_EXACT) numeric.evaluate(submission, version);
        submissions.saveAndFlush(submission);
        if (spec.evaluation().mode() == BenchmarkSpec.EvaluationMode.MATH_STRUCTURED) graders.evaluateMath(submission, version);
        if (Set.of(BenchmarkSpec.EvaluationMode.HIDDEN_TESTS, BenchmarkSpec.EvaluationMode.HTTP_TESTS).contains(spec.evaluation().mode()) && graders.exists(version.id)) execution.enqueue(submission, version);
        audit.record(actor.id(), "SUBMISSION_SEALED", id, submission.contentHash); return view(submission, true);
    }
    @Transactional public void hide(Actor actor, String id, String note) {
        actor.requireAdmin(); var submission = submissions.lock(id).orElseThrow(ApiException::missing);
        submission.status = "HIDDEN"; submission.moderationNote = note;
        audit.record(actor.id(), "SUBMISSION_HIDDEN", id, note);
    }
    public Submission publicSubmission(String id) {
        var submission = submissions.findById(id).orElseThrow(ApiException::missing);
        if (!submission.status.equals("SEALED")) throw ApiException.missing(); benchmarks.published(submission.versionId); return submission;
    }
    public Submission readable(String id, Actor actor) {
        var submission = submissions.findById(id).orElseThrow(ApiException::missing);
        if (actor != null && (actor.admin() || actor.id().equals(submission.ownerId))) return submission;
        return publicSubmission(id);
    }
    public View detail(String id, Actor actor) { return view(readable(id, actor), actor != null); }
    public PageResult<View> list(String versionId, int page, int size) {
        benchmarks.published(versionId);
        if (page < 0 || size < 1 || size > 100) throw ApiException.bad("Invalid pagination");
        return PageResult.of(submissions.findByVersionIdAndStatus(versionId, "SEALED", PageRequest.of(page, size, Sort.by("sealedAt").descending())).map(s -> view(s, false)));
    }
    public PageResult<View> mine(Actor actor, int page, int size) { Db.offset(page,size); return PageResult.of(submissions.findByOwnerId(actor.id(),PageRequest.of(page,size,Sort.by("createdAt").descending())).map(s -> view(s,true))); }
    public View view(Submission submission, boolean privateView) {
        // Draft owner views intentionally work even if the parent version has been withdrawn.
        var spec = benchmarks.spec(versions.findById(submission.versionId).orElseThrow());
        var run = json.read(submission.runConfigJson, RunConfig.class);
        String condition = run.humanEdited() || run.attempts() > spec.limits().maxAttempts() || run.totalTokens() > spec.limits().maxTokens()
            || run.durationSeconds() > spec.limits().maxSeconds() || (run.networkUsed() && !spec.permissions().network()) ? "DECLARED_OUT_OF_RULES" : "UNVERIFIED";
        AssetService.AssetView asset = submission.assetId == null ? null : assets.view(assetRepository.findById(submission.assetId).orElseThrow());
        String previewUrl = asset != null && asset.staticSite() && submission.status.equals("SEALED") ? previewBase + "/submissions/" + submission.id + "/site/index.html" : null;
        String evaluationStatus = !submission.status.equals("SEALED") ? "NOT_RUN" : switch (spec.evaluation().mode()) {
            case NUMERIC_EXACT, MATH_STRUCTURED -> "EVALUATED";
            case HUMAN_PAIRWISE, HUMAN_RUBRIC -> "HUMAN_EVALUATION_AVAILABLE";
            default -> execution.status(submission.id);
        };
        return new View(submission.id, submission.versionId, submission.status, submission.provenance, submission.leaderboardEligibility,
            condition, run, submission.textContent, asset, submission.contentHash, submission.createdAt, submission.sealedAt, previewUrl, evaluationStatus);
    }
    private void validateOutput(String owner, BenchmarkSpec spec, String text, String assetId) {
        if (spec.output().kind() == BenchmarkSpec.OutputKind.TEXT) {
            if (text == null || text.isBlank() || assetId != null) throw ApiException.bad("TEXT output requires textContent and no assetId");
        } else {
            if (assetId == null || text != null) throw ApiException.bad("File output requires assetId and no textContent");
            var asset = assets.owned(assetId, owner, "SUBMISSION");
            if (spec.output().kind() == BenchmarkSpec.OutputKind.STATIC_SITE && !asset.staticSite) throw ApiException.bad("Static site must contain index.html");
            for (String required : spec.output().requiredFiles())
                if (!asset.filename.equals(required) && !storage.contains(asset.id, required)) throw ApiException.bad("Missing required output file: " + required);
        }
    }
}
