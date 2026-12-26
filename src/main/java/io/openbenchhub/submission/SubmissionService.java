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
    @org.springframework.beans.factory.annotation.Autowired private io.openbenchhub.auth.OperationPolicy policy;
    @org.springframework.beans.factory.annotation.Autowired private Db db;
    @org.springframework.beans.factory.annotation.Autowired private VisionService vision;
    @org.springframework.beans.factory.annotation.Autowired private SubmissionMetadataService metadata;
    private final io.openbenchhub.model.ModelIdentityService identities;
    private final io.openbenchhub.execution.GraderService graders; private final io.openbenchhub.execution.ExecutionService execution;
    private final Submissions submissions; private final BenchmarkService benchmarks; private final AssetService assets;
    private final LocalStorage storage; private final Json json; private final Audit audit; private final NumericEvaluator numeric;
    private final String previewBase;
    private final UploaderNames uploaders;
    private final Versions versions; private final Assets assetRepository;
    public SubmissionService(Submissions submissions, BenchmarkService benchmarks, AssetService assets,
        LocalStorage storage, Json json, Audit audit, NumericEvaluator numeric, Versions versions, Assets assetRepository, io.openbenchhub.execution.GraderService graders, io.openbenchhub.execution.ExecutionService execution,
        io.openbenchhub.model.ModelIdentityService identities, UploaderNames uploaders, @Value("${app.preview-base-url}") String previewBase) {
        this.uploaders=uploaders;
        this.identities=identities;
        this.graders=graders; this.execution=execution; this.submissions = submissions; this.benchmarks = benchmarks; this.assets = assets; this.storage = storage;
        this.json = json; this.audit = audit; this.numeric = numeric; this.previewBase = previewBase.replaceAll("/+$", "");
        this.versions = versions; this.assetRepository = assetRepository;
    }
    public record CreateInput(@NotBlank @Pattern(regexp = "[0-9a-f]{64}") String manifestHash,
        @NotNull @Valid RunConfig run, @Size(max = 200000) @Schema(nullable = true) String textContent,
        @Pattern(regexp = "[0-9a-f-]{36}") @Schema(nullable = true) String assetId,
        @Pattern(regexp = "[0-9a-f-]{36}") @Schema(nullable = true) @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) String modelIdentityId,
        @Schema(nullable = true, description = "False preserves the declared name without associating a model identity. Omission retains legacy automatic association.") @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) Boolean associateModel) {
        public CreateInput(String hash,RunConfig run,String text,String asset){this(hash,run,text,asset,null);}
        public CreateInput(String hash,RunConfig run,String text,String asset,String model){this(hash,run,text,asset,model,null);}
    }
    public record View(String id, String versionId, String status, String provenance, String leaderboardEligibility,
        String conditionStatus, RunConfig run, @Schema(nullable = true) String textContent, @Schema(nullable = true) AssetService.AssetView asset,
        @Schema(nullable = true) String contentHash, Instant createdAt, @Schema(nullable = true) Instant sealedAt,
        @Schema(nullable = true) String previewUrl, String evaluationStatus,
        @Schema(nullable=true) io.openbenchhub.model.ModelIdentityService.ModelIdentityView modelIdentity,
        String uploaderDisplayName, long revision, @Schema(nullable=true) String previewEntrypoint,
        boolean ownerHidden, boolean modelAssociationEnabled, SubmissionMetadataService.State modelMetadata,
        String benchmarkTitle,String benchmarkVersion) {}
    public record UpdateInput(@Min(0) long revision, @NotNull @Valid RunConfig run,
        @Size(max=200000) @Schema(nullable=true) String textContent,
        @Pattern(regexp="[0-9a-f-]{36}") @Schema(nullable=true) String assetId,
        @Size(max=180) @Schema(nullable=true) String previewEntrypoint,
        @Pattern(regexp="[0-9a-f-]{36}") @Schema(nullable=true) String modelIdentityId,
        @Schema(nullable=true) Boolean associateModel) {
        public UpdateInput(long revision,RunConfig run,String text,String asset,String entry,String model){this(revision,run,text,asset,entry,model,null);}
    }
    public record PreviewInput(@Size(max=180) @Schema(nullable=true) String entrypoint) {}
    public record PreviewSession(String previewUrl, Instant expiresAt, String entrypoint) {}
    public record PrivatePreview(Submission submission, String entrypoint) {}
    private Submission draft(Actor actor,String id) {
        actor.requireScope(io.openbenchhub.auth.AgentPermissions.WRITE);
        var s=submissions.lock(id).orElseThrow(ApiException::missing);
        actor.requireOwner(s.ownerId);
        if(!s.status.equals("DRAFT"))throw ApiException.conflict("只有草稿可以编辑或创建私有预览。");
        return s;
    }
    @Transactional public View update(Actor actor,String id,UpdateInput input) {
        policy.active(actor);
        var s=draft(actor,id);
        if(s.revision!=input.revision())throw ApiException.conflict("草稿已被更新，请重新读取后再保存。");
        var spec=benchmarks.spec(versions.findById(s.versionId).orElseThrow(ApiException::missing));
        validateOutput(s.ownerId,spec,input.textContent(),input.assetId(),input.previewEntrypoint());
        var before=json.read(s.runConfigJson,RunConfig.class);
        boolean associate=input.associateModel()==null?s.modelAssociationEnabled:input.associateModel();
        validateAssociation(associate,input.modelIdentityId());
        if(metadata.managed(id))metadata.draftChanged(actor,s,metadata.effective(id),input.run(),input.modelIdentityId(),associate);
        else if(associate!=s.modelAssociationEnabled || !Objects.equals(before.model(),input.run().model()) || !Objects.equals(before.provider(),input.run().provider()) || input.modelIdentityId()!=null) {
            policy.consume(actor,io.openbenchhub.auth.OperationPolicy.Operation.MODEL_METADATA_UPDATE,1);
            db.jdbc.update("delete from submission_model_assignments where submission_id=?",id);
            if(associate && input.run().model()!=null && !input.run().model().isBlank())identities.assign(actor,id,input.run().model(),input.run().provider(),input.modelIdentityId());
        }
        s.modelAssociationEnabled=associate;
        s.runConfigJson=json.write(input.run());s.textContent=input.textContent();s.assetId=input.assetId();s.previewEntrypoint=input.previewEntrypoint();
        db.jdbc.update("delete from draft_preview_sessions where submission_id=?",id);
        submissions.saveAndFlush(s);audit.record(actor.id(),"SUBMISSION_DRAFT_UPDATED",id,"Private draft updated");
        return view(s,true,actor);
    }
    @Transactional public void delete(Actor actor,String id) {
        policy.active(actor);
        actor.requireScope(io.openbenchhub.auth.AgentPermissions.WRITE);
        var s=submissions.lock(id).orElseThrow(ApiException::missing);actor.requireOwner(s.ownerId);
        if(s.status.equals("DELETED"))return;
        if(s.sealedAt!=null) {
            // Retain sealed bytes, hashes and evaluation evidence; only public availability changes.
            s.status="DELETED";
            db.jdbc.update("delete from draft_preview_sessions where submission_id=?",id);
            submissions.saveAndFlush(s);audit.record(actor.id(),"SUBMISSION_OWNER_DELETED",id,"Published artifact removed by uploader; sealed evidence retained");
            return;
        }
        if(!s.status.equals("DRAFT"))throw ApiException.conflict("此作品当前不能删除。");
        String asset=s.assetId;
        s.status="DELETED";s.assetId=null;s.textContent=null;s.previewEntrypoint=null;
        db.jdbc.update("delete from draft_preview_sessions where submission_id=?",id);
        submissions.saveAndFlush(s);
        if(asset!=null)assets.discardDetached(asset,s.ownerId);
        audit.record(actor.id(),"SUBMISSION_DRAFT_DELETED",id,"Private draft deleted; sealed submissions are immutable");
    }
    @Transactional public View hideOwn(Actor actor,String id) {
        policy.active(actor);
        var s=ownedPublished(actor,id,io.openbenchhub.auth.AgentPermissions.WRITE);
        if(s.ownerHidden)return view(s,true,actor);
        s.ownerHidden=true;if(s.status.equals("SEALED"))s.status="OWNER_HIDDEN";
        submissions.saveAndFlush(s);audit.record(actor.id(),"SUBMISSION_OWNER_HIDDEN",id,"Hidden by uploader");return view(s,true,actor);
    }
    @Transactional public View restoreOwn(Actor actor,String id) {
        policy.active(actor);
        var s=ownedPublished(actor,id,io.openbenchhub.auth.AgentPermissions.PUBLISH);
        if(!s.ownerHidden)return view(s,true,actor);
        if(s.status.equals("OWNER_HIDDEN")) {benchmarks.published(s.versionId);s.status="SEALED";}
        s.ownerHidden=false;
        submissions.saveAndFlush(s);audit.record(actor.id(),"SUBMISSION_OWNER_RESTORED",id,"Uploader visibility restored; moderation remains enforced");return view(s,true,actor);
    }
    private Submission ownedPublished(Actor actor,String id,String scope) {
        actor.requireScope(scope);
        var s=submissions.lock(id).orElseThrow(ApiException::missing);
        if(!actor.id().equals(s.ownerId))throw ApiException.forbidden();
        if(s.status.equals("DELETED"))throw ApiException.missing();
        if(s.sealedAt==null || !Set.of("SEALED","HIDDEN","OWNER_HIDDEN").contains(s.status))throw ApiException.conflict("只有已发布作品可以隐藏或恢复。");
        return s;
    }
    private void validateAssociation(boolean associate,String id) {
        if(!associate && id!=null)throw ApiException.bad("不关联模型时，请清空模型档案选择。");
    }
    @Transactional public PreviewSession previewSession(Actor actor,String id,PreviewInput input) {
        policy.active(actor);
        var s=draft(actor,id);
        if(s.assetId==null)throw ApiException.bad("文本草稿无需网页预览。");
        var asset=assets.owned(s.assetId,s.ownerId,"SUBMISSION");
        String selected=storage.previewEntrypoint(asset,input.entrypoint()==null?s.previewEntrypoint:input.entrypoint());
        if(!asset.staticSite || selected==null)throw ApiException.bad("此附件没有可运行的网页入口。");
        byte[] bytes=new byte[32];new java.security.SecureRandom().nextBytes(bytes);
        String token=HexFormat.of().formatHex(bytes);Instant expires=Instant.now().plusSeconds(1200);
        db.jdbc.update("insert into draft_preview_sessions values (?,?,?,?,?)",Json.hash(token),id,s.revision,selected,java.sql.Timestamp.from(expires));
        return new PreviewSession(previewBase+"/drafts/"+token+"/site/index.html",expires,selected);
    }
    @Transactional(readOnly=true) public PrivatePreview privatePreview(String token) {
        if(!token.matches("[0-9a-f]{64}"))throw ApiException.missing();
        var rows=db.jdbc.queryForList("select * from draft_preview_sessions where token_hash=? and expires_at > UTC_TIMESTAMP(6)",Json.hash(token));
        if(rows.isEmpty())throw ApiException.missing();var session=rows.getFirst();
        var s=submissions.findById(Db.str(session,"submission_id")).orElseThrow(ApiException::missing);
        if(db.jdbc.queryForObject("select disabled from user_accounts where id=?",Boolean.class,s.ownerId))throw ApiException.missing();
        if(!s.status.equals("DRAFT") || s.revision!=((Number)session.get("revision")).longValue())throw ApiException.missing();
        return new PrivatePreview(s,Db.str(session,"entrypoint"));
    }
    @Transactional(isolation=org.springframework.transaction.annotation.Isolation.READ_COMMITTED) public View create(Actor actor, String versionId, String idempotencyKey, CreateInput input) {
        policy.active(actor);
        if (!idempotencyKey.matches("[A-Za-z0-9_-]{8,80}")) throw ApiException.bad("Idempotency-Key must be 8 to 80 ASCII letters, digits, underscores or hyphens");
        String requestHash = Json.hash(json.canonical(Map.of("versionId", versionId, "input", input)));
        var existing = submissions.findByOwnerIdAndIdempotencyKey(actor.id(), idempotencyKey);
        if (existing.isPresent()) {
            if(existing.get().status.equals("DELETED"))throw ApiException.conflict("This submission was deleted; use a new Idempotency-Key for a new submission");
            if (!existing.get().requestHash.equals(requestHash)) throw ApiException.conflict("Idempotency-Key was used for a different request");
            return view(existing.get(), true,actor);
        }
        policy.consume(actor,io.openbenchhub.auth.OperationPolicy.Operation.SUBMISSION_CREATE,1);
        var version = benchmarks.published(versionId); var spec = benchmarks.spec(version);
        if (!version.manifestHash.equals(input.manifestHash)) throw ApiException.conflict("Manifest digest mismatch");
        if (spec.kind() == BenchmarkSpec.Kind.EXTERNAL_INDEX) throw ApiException.bad("External index entries do not accept local submissions");
        validateOutput(actor.id(), spec, input.textContent, input.assetId);
        boolean associate=!Boolean.FALSE.equals(input.associateModel) && input.run.model()!=null && !input.run.model().isBlank();validateAssociation(associate,input.modelIdentityId);
        var submission = new Submission(); submission.ownerId = actor.id(); submission.versionId = versionId;
        submission.modelAssociationEnabled=associate;
        submission.idempotencyKey = idempotencyKey; submission.requestHash = requestHash;
        submission.runConfigJson = json.write(input.run); submission.textContent = input.textContent; submission.assetId = input.assetId;
        submissions.saveAndFlush(submission);
        if(associate && actor.agentGrantId()==null)identities.assign(actor,submission.id,input.run.model(),input.run.provider(),input.modelIdentityId);
        metadata.initialize(actor,submission,input.run,associate);
        audit.record(actor.id(), "SUBMISSION_CREATED", submission.id, "SELF_REPORTED"); return view(submission, true,actor);
    }
    @Transactional public View seal(Actor actor, String id) {
        policy.active(actor);
        var submission = submissions.lock(id).orElseThrow(ApiException::missing); actor.requireOwner(submission.ownerId);
        if (submission.status.equals("SEALED")) return view(submission, true,actor);
        if (!submission.status.equals("DRAFT")) throw ApiException.conflict("Only draft submissions can be sealed");
        policy.consume(actor,io.openbenchhub.auth.OperationPolicy.Operation.SUBMISSION_PUBLISH,1);
        var version = benchmarks.published(submission.versionId); var spec = benchmarks.spec(version);
        validateOutput(submission.ownerId, spec, submission.textContent, submission.assetId,submission.previewEntrypoint);
        var content = new LinkedHashMap<String, Object>(); content.put("versionId", version.id); content.put("manifestHash", version.manifestHash);
        content.put("textContent", submission.textContent); content.put("run", json.tree(submission.runConfigJson));
        content.put("assetSha256", submission.assetId == null ? null : assets.owned(submission.assetId, submission.ownerId, "SUBMISSION").sha256);
        if(submission.previewEntrypoint!=null)content.put("previewEntrypoint",submission.previewEntrypoint);
        submission.contentHash = Json.hash(json.canonical(content)); submission.sealedAt = Instant.now(); submission.status = "SEALED";
        if (spec.evaluation().mode() == BenchmarkSpec.EvaluationMode.NUMERIC_EXACT) numeric.evaluate(submission, version);
        if (spec.evaluation().mode() == BenchmarkSpec.EvaluationMode.IMAGE_ANSWERS) vision.evaluate(submission, version);
        submissions.saveAndFlush(submission);
        db.jdbc.update("delete from draft_preview_sessions where submission_id=?",id);
        if (spec.evaluation().mode() == BenchmarkSpec.EvaluationMode.MATH_STRUCTURED) graders.evaluateMath(submission, version);
        if (Set.of(BenchmarkSpec.EvaluationMode.HIDDEN_TESTS, BenchmarkSpec.EvaluationMode.HTTP_TESTS).contains(spec.evaluation().mode()) && graders.exists(version.id)) execution.enqueue(submission, version);
        audit.record(actor.id(), "SUBMISSION_SEALED", id, submission.contentHash); return view(submission, true,actor);
    }
    @Transactional public void hide(Actor actor, String id, String note) {
        policy.active(actor);
        actor.requireAdmin(); var submission = submissions.lock(id).orElseThrow(ApiException::missing);
        if (submission.status.equals("HIDDEN")) return;
        if (!Set.of("SEALED","OWNER_HIDDEN").contains(submission.status)) throw ApiException.conflict("只有已发布作品可以隐藏，草稿不会公开展示。");
        submission.status = "HIDDEN"; submission.moderationNote = note;
        audit.record(actor.id(), "SUBMISSION_HIDDEN", id, note);
    }
    @Transactional public void restore(Actor actor, String id, String note) {
        policy.active(actor);
        actor.requireAdmin(); var submission = submissions.lock(id).orElseThrow(ApiException::missing);
        if (submission.status.equals("SEALED")) return;
        if (!submission.status.equals("HIDDEN") || submission.sealedAt == null || submission.contentHash == null)
            throw ApiException.conflict("只有已封存后隐藏的作品可以恢复，草稿不能通过此操作发布。");
        benchmarks.published(submission.versionId);
        submission.status = submission.ownerHidden?"OWNER_HIDDEN":"SEALED"; submission.moderationNote = note;
        audit.record(actor.id(), "SUBMISSION_RESTORED", id, note);
    }
    public Submission publicSubmission(String id) {
        var submission = submissions.findById(id).orElseThrow(ApiException::missing);
        if (!submission.status.equals("SEALED")) throw ApiException.missing(); benchmarks.published(submission.versionId); return submission;
    }
    public Submission readable(String id, Actor actor) {
        var submission = submissions.findById(id).orElseThrow(ApiException::missing);
        if(submission.status.equals("DELETED"))throw ApiException.missing();
        if (actor != null && (actor.admin() || actor.id().equals(submission.ownerId))) return submission;
        return publicSubmission(id);
    }
    @Transactional(readOnly=true,isolation=org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public View detail(String id, Actor actor) { return view(readable(id, actor), actor != null,actor); }
    @Transactional(readOnly=true,isolation=org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public PageResult<View> list(String versionId, int page, int size) {
        benchmarks.published(versionId);
        Db.offset(page,size);
        return PageResult.of(submissions.findByVersionIdAndStatus(versionId, "SEALED", PageRequest.of(page, size, Sort.by("sealedAt","id").descending())).map(s -> view(s, false)));
    }
    @Transactional(readOnly=true,isolation=org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public PageResult<View> mine(Actor actor,int page,int size) { return mine(actor,page,size,false); }
    @Transactional(readOnly=true,isolation=org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public PageResult<View> mine(Actor actor,int page,int size,boolean pendingMetadata) {
        int offset=Db.offset(page,size);
        String where=" from effective_submissions s where s.owner_id=? and s.status<>'DELETED'"+(pendingMetadata?" and s.metadata_pending=true":"");
        long count=db.jdbc.queryForObject("select count(*)"+where,Long.class,actor.id());
        var items=db.jdbc.queryForList("select s.id"+where+" order by s.created_at desc,s.id desc limit ? offset ?",String.class,actor.id(),size,offset)
            .stream().map(id->view(submissions.findById(id).orElseThrow(),true,actor)).toList();
        return new PageResult<>(items,page,size,count,(int)((count+size-1)/size));
    }
    public View view(Submission submission, boolean privateView) {
        return view(submission,privateView,null);
    }
    private View view(Submission submission, boolean privateView,Actor actor) {
        // Draft owner views intentionally work even if the parent version has been withdrawn.
        var version=versions.findById(submission.versionId).orElseThrow();
        var spec = benchmarks.spec(version);
        var run = metadata.effective(submission.id);
        var modelMetadata=metadata.state(submission.id,actor);
        String condition = run.outsideRules(spec) ? "DECLARED_OUT_OF_RULES"
            : run.declarationsComplete() ? "UNVERIFIED" : "INCOMPLETE_DECLARATION";
        AssetService.AssetView asset = submission.assetId == null ? null : assets.view(assetRepository.findById(submission.assetId).orElseThrow());
        String previewUrl = asset != null && asset.staticSite() && submission.status.equals("SEALED") ? previewBase + "/submissions/" + submission.id + "/site/index.html" : null;
        String evaluationStatus = !submission.status.equals("SEALED") ? "NOT_RUN" : switch (spec.evaluation().mode()) {
            case NUMERIC_EXACT, MATH_STRUCTURED, IMAGE_ANSWERS -> "EVALUATED";
            case HUMAN_PAIRWISE, HUMAN_RUBRIC -> "HUMAN_EVALUATION_AVAILABLE";
            default -> execution.status(submission.id);
        };
        return new View(submission.id, submission.versionId, submission.status, submission.provenance, submission.leaderboardEligibility,
            condition, run, submission.textContent, asset, submission.contentHash, submission.createdAt, submission.sealedAt, previewUrl, evaluationStatus,identities.forSubmission(submission.id),
            uploaders.displayName(submission.ownerId),submission.revision,submission.previewEntrypoint,submission.ownerHidden,modelMetadata.associateModel(),modelMetadata,spec.title(),version.number);
    }
    private void validateOutput(String owner, BenchmarkSpec spec, String text, String assetId) {
        validateOutput(owner,spec,text,assetId,null);
    }
    private void validateOutput(String owner, BenchmarkSpec spec, String text, String assetId,String entrypoint) {
        if(entrypoint!=null && spec.output().kind()!=BenchmarkSpec.OutputKind.STATIC_SITE)throw ApiException.bad("只有网页作品可以选择 HTML 入口。");
        if (spec.output().kind() == BenchmarkSpec.OutputKind.TEXT) {
            if (text == null || text.isBlank() || assetId != null) throw ApiException.bad("TEXT output requires textContent and no assetId");
        } else {
            if (assetId == null || text != null) throw ApiException.bad("File output requires assetId and no textContent");
            var asset = assets.owned(assetId, owner, "SUBMISSION");
            if(entrypoint!=null)storage.previewEntrypoint(asset,entrypoint);
            if (spec.output().kind() == BenchmarkSpec.OutputKind.STATIC_SITE && !asset.staticSite) throw ApiException.bad(storage.previewInfo(asset).message());
            if (spec.output().kind() == BenchmarkSpec.OutputKind.IMAGE_SET && assets.view(asset).imageSet()==null) throw ApiException.bad("请通过图片集上传入口提交图片作品。");
            for (String required : spec.output().requiredFiles())
                if (!asset.filename.equals(required) && !(spec.output().kind()==BenchmarkSpec.OutputKind.STATIC_SITE ? storage.containsPreview(asset,required,entrypoint) : storage.contains(asset.id, required))) throw ApiException.bad("Missing required output file: " + required);
        }
    }
}
