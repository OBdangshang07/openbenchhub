package io.openbenchhub.submission;

import io.openbenchhub.auth.*;
import io.openbenchhub.common.*;
import io.openbenchhub.model.ModelIdentityService;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.Instant;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static io.openbenchhub.common.Db.*;

@Service
public class SubmissionMetadataService {
    private final Db db;
    private final Json json;
    private final ModelIdentityService models;
    private final OperationPolicy policy;
    private final UploaderNames names;

    public SubmissionMetadataService(Db db, Json json, ModelIdentityService models, OperationPolicy policy, UploaderNames names) {
        this.db=db; this.json=json; this.models=models; this.policy=policy; this.names=names;
    }

    @Schema(name="SubmissionModelMetadata")
    public record State(long revision, @Schema(nullable=true) String model, @Schema(nullable=true) String modelIdentityId,
        String modelStatus, String modelSource, @Schema(nullable=true) String reasoningEffort,
        String reasoningStatus, String reasoningSource, boolean associateModel, boolean pending, boolean canEdit) {
        State historical() { return new State(revision,model,modelIdentityId,modelStatus,modelSource,reasoningEffort,reasoningStatus,reasoningSource,associateModel,pending,false); }
    }
    @Schema(name="SubmissionMetadataChange")
    public record Change(@Size(max=160) @Schema(nullable=true) String model,
        @Pattern(regexp="[0-9a-f-]{36}") @Schema(nullable=true) String modelIdentityId,
        @Pattern(regexp="CONFIRMED|UNKNOWN") @Schema(nullable=true) String modelStatus,
        @Size(max=80) @Schema(nullable=true) String reasoningEffort,
        @Pattern(regexp="CONFIRMED|UNKNOWN|NOT_OFFERED") @Schema(nullable=true) String reasoningStatus,
        @Size(max=1000) @Schema(nullable=true) String note,
        @Schema(nullable=true) Boolean associateModel) {}
    @Schema(name="SubmissionMetadataUpdate")
    public record Update(@Min(0) long revision, @NotNull @Valid Change change) {}
    @Schema(name="SubmissionMetadataTarget")
    public record Target(@NotBlank @Pattern(regexp="[0-9a-f-]{36}") String id, @Min(0) long revision) {}
    @Schema(name="SubmissionMetadataBatch")
    public record Batch(@NotEmpty @Size(max=50) List<@Valid Target> targets, @NotNull @Valid Change change) {}
    @Schema(name="SubmissionMetadataHistory")
    public record History(long revision, State before, State after, String actorDisplayName,
        Instant createdAt, @Schema(nullable=true) String note) {}

    private String clean(String value) {
        return value==null || value.isBlank()?null:value.strip();
    }

    private Map<String,Object> submission(String id) {
        return db.one("select * from submissions where id=?",id);
    }

    private Map<String,Object> metadata(String id) {
        var rows=db.jdbc.queryForList("select * from submission_model_metadata where submission_id=?",id);
        return rows.isEmpty()?null:rows.getFirst();
    }

    public boolean managed(String id) { return metadata(id)!=null; }

    public State state(String id, Actor actor) {
        return state(submission(id), metadata(id), actor);
    }

    private State state(Map<String,Object> submission, Map<String,Object> metadata, Actor actor) {
        String id=str(submission,"id");
        var original=json.read(str(submission,"run_config_json"),RunConfig.class);
        var assignments=db.jdbc.queryForList("select model_identity_id,basis from submission_model_assignments where submission_id=?",id);
        var assignment=assignments.isEmpty()?null:assignments.getFirst();
        boolean controlled="PLATFORM_CONTROLLED".equals(str(submission,"provenance"));
        boolean locked=assignment!=null && "ADMIN_CORRECTION".equals(str(assignment,"basis"));
        String identity=assignment==null?null:str(assignment,"model_identity_id");
        if(identity!=null)identity=models.canonical(identity).id();
        String model=metadata==null?original.model():str(metadata,"model_name");
        if(locked && identity!=null)model=models.detail(identity).displayName();
        String source=controlled?"PLATFORM":locked?"ADMIN":metadata==null?"LEGACY":str(metadata,"model_source");
        String modelStatus=controlled || locked?"CONFIRMED":metadata==null?"LEGACY":str(metadata,"model_status");
        String reasoningStatus=controlled?"CONFIRMED":metadata==null?"LEGACY":str(metadata,"reasoning_status");
        boolean editable=actor!=null && actor.agentGrantId()==null && !controlled && !"DELETED".equals(str(submission,"status"))
            && (actor.admin() || actor.id().equals(str(submission,"owner_id")) && !locked);
        return new State(metadata==null?0:((Number)metadata.get("revision")).longValue(),model,identity,modelStatus,source,
            metadata==null?original.reasoningEffort():str(metadata,"reasoning_effort"),reasoningStatus,
            controlled?"PLATFORM":metadata==null?"LEGACY":str(metadata,"reasoning_source"),
            metadata==null?Boolean.TRUE.equals(submission.get("model_association_enabled")):Boolean.TRUE.equals(metadata.get("associate_model")),
            "PENDING".equals(modelStatus) || "PENDING".equals(reasoningStatus),editable);
    }

    public RunConfig effective(String id) {
        return json.read(str(db.one("select run_config_json from effective_submissions where id=?",id),"run_config_json"),RunConfig.class);
    }

    @Transactional public void initialize(Actor actor, Submission submission, RunConfig run, boolean associate) {
        boolean agent=actor.agentGrantId()!=null;
        String source=agent?"AGENT":"UPLOADER";
        String model=clean(run.model()), effort=clean(run.reasoningEffort());
        db.jdbc.update("insert into submission_model_metadata values (?,?,?,?,?,?,?,?,1,?)",submission.id,model,effort,
            agent || model==null?"PENDING":"CONFIRMED",agent || effort==null?"PENDING":"CONFIRMED",source,source,associate,now());
    }

    private void validate(Change change) {
        if(change.modelStatus()==null && change.reasoningStatus()==null)throw ApiException.bad("请选择需要填写的模型或推理强度。");
        if("CONFIRMED".equals(change.modelStatus()) && (clean(change.model())==null || ModelIdentityService.key(change.model()).isEmpty()))throw ApiException.bad("请填写实际模型名称，或选择型号不清楚。");
        if(change.model()!=null && change.model().codePoints().anyMatch(Character::isISOControl))throw ApiException.bad("模型名称包含无效字符。");
        if(change.modelStatus()==null && (change.model()!=null || change.modelIdentityId()!=null))throw ApiException.bad("修改模型时需要确认型号状态。");
        if(!"CONFIRMED".equals(change.modelStatus()) && change.modelIdentityId()!=null)throw ApiException.bad("型号未知时请清空模型选择。");
        if("CONFIRMED".equals(change.reasoningStatus()) && clean(change.reasoningEffort())==null)throw ApiException.bad("请填写实际推理档位，或选择不清楚。");
        if(change.reasoningStatus()==null && change.reasoningEffort()!=null)throw ApiException.bad("修改推理强度时需要确认档位状态。");
    }

    private Map<String,Object> lockEditable(Actor actor,String id) {
        if(actor.agentGrantId()!=null)throw ApiException.forbidden();
        var row=db.one("select * from submissions where id=? for update",id);
        if(!actor.admin() && !actor.id().equals(str(row,"owner_id")))throw ApiException.forbidden();
        if("DELETED".equals(str(row,"status")))throw ApiException.missing();
        if(!state(row,metadata(id),actor).canEdit())throw ApiException.conflict("这份作品的模型信息由平台或管理端维护。");
        return row;
    }

    @Transactional public State update(Actor actor,String id,Update input) {
        policy.consume(actor,OperationPolicy.Operation.MODEL_METADATA_UPDATE,1); validate(input.change());
        return apply(actor,lockEditable(actor,id),input.revision(),input.change(),true);
    }

    @Transactional public List<State> batch(Actor actor,Batch input) {
        policy.consume(actor,OperationPolicy.Operation.MODEL_METADATA_UPDATE,input.targets().size()); validate(input.change());
        var sorted=new TreeMap<String,Target>();
        for(var target:input.targets())if(sorted.put(target.id(),target)!=null)throw ApiException.bad("同一作品只能选择一次。");
        var rows=new LinkedHashMap<String,Map<String,Object>>();
        for(var target:sorted.values()) {
            var row=lockEditable(actor,target.id());
            if(state(row,metadata(target.id()),actor).revision()!=target.revision())throw ApiException.conflict("部分作品信息已被修改，请刷新后重新核对。");
            rows.put(target.id(),row);
        }
        var result=new HashMap<String,State>();
        for(var target:sorted.values())result.put(target.id(),apply(actor,rows.get(target.id()),target.revision(),input.change(),true));
        return input.targets().stream().map(target->result.get(target.id())).toList();
    }

    private State apply(Actor actor,Map<String,Object> row,long revision,Change change,boolean bumpSubmission) {
        String id=str(row,"id"); var before=state(row,metadata(id),actor);
        if(before.revision()!=revision)throw ApiException.conflict("模型信息已被更新，请刷新后再保存。");
        String model=change.modelStatus()==null?before.model():"CONFIRMED".equals(change.modelStatus())?clean(change.model()):null;
        String effort=change.reasoningStatus()==null?before.reasoningEffort():"CONFIRMED".equals(change.reasoningStatus())?clean(change.reasoningEffort()):null;
        String modelStatus=change.modelStatus()==null?before.modelStatus():change.modelStatus();
        String reasoningStatus=change.reasoningStatus()==null?before.reasoningStatus():change.reasoningStatus();
        String source=actor.id().equals(str(row,"owner_id"))?"UPLOADER":"ADMIN";
        String modelSource=change.modelStatus()==null?before.modelSource():source;
        String reasoningSource=change.reasoningStatus()==null?before.reasoningSource():source;
        boolean associate=change.modelStatus()==null?before.associateModel():model!=null && !Boolean.FALSE.equals(change.associateModel());
        // Legacy fields become explicit declarations when first saved, including partial updates.
        if("LEGACY".equals(modelStatus))modelStatus=model==null?"UNKNOWN":"CONFIRMED";
        if("LEGACY".equals(reasoningStatus))reasoningStatus=effort==null?"UNKNOWN":"CONFIRMED";
        if(change.modelStatus()!=null) {
            var original=json.read(str(row,"run_config_json"),RunConfig.class);
            models.replaceDeclaration(actor,id,model,original.provider(),change.modelIdentityId(),associate);
        }
        long next=revision+1;
        db.jdbc.update("insert into submission_model_metadata values (?,?,?,?,?,?,?,?,?,?) on duplicate key update model_name=values(model_name),reasoning_effort=values(reasoning_effort),model_status=values(model_status),reasoning_status=values(reasoning_status),model_source=values(model_source),reasoning_source=values(reasoning_source),associate_model=values(associate_model),revision=values(revision),updated_at=values(updated_at)",
            id,model,effort,modelStatus,reasoningStatus,modelSource,reasoningSource,associate,next,now());
        if(bumpSubmission)db.jdbc.update("update submissions set revision=revision+1 where id=?",id);
        var after=state(row,metadata(id),actor);
        db.jdbc.update("insert into submission_metadata_events values (?,?,?,?,?,?,?,?)",id(),id,next,actor.id(),json.write(before.historical()),json.write(after.historical()),change.note()==null?"":change.note().strip(),now());
        models.metadataCorrected(actor,id);
        return after;
    }

    @Transactional public void draftChanged(Actor actor,Submission submission,RunConfig previous,RunConfig updated,String modelId,boolean associate) {
        var current=metadata(submission.id);
        if(current==null)return;
        var row=submission(submission.id); var before=state(row,current,actor);
        boolean changed=!Objects.equals(previous.model(),updated.model()) || !Objects.equals(previous.reasoningEffort(),updated.reasoningEffort())
            || associate!=before.associateModel() || modelId!=null && !Objects.equals(modelId,before.modelIdentityId());
        if(!changed)return;
        if(actor.agentGrantId()!=null) {
            if(!"AGENT".equals(before.modelSource()) || !"AGENT".equals(before.reasoningSource()))throw ApiException.conflict("用户已在网站确认模型信息，请保留网页中的更正。");
            db.jdbc.update("update submission_model_metadata set model_name=?,reasoning_effort=?,associate_model=?,revision=revision+1,updated_at=? where submission_id=?",clean(updated.model()),updated.reasoningEffort(),associate,now(),submission.id);
            return;
        }
        if(!before.canEdit())throw ApiException.conflict("这份作品的模型信息由管理端维护。");
        policy.consume(actor,OperationPolicy.Operation.MODEL_METADATA_UPDATE,1);
        var change=new Change(updated.model(),modelId,clean(updated.model())==null?"UNKNOWN":"CONFIRMED",updated.reasoningEffort(),updated.reasoningEffort()==null?"UNKNOWN":"CONFIRMED",null,associate);
        validate(change);
        apply(actor,row,before.revision(),change,false);
    }

    public List<History> history(String id,Actor actor) {
        var row=submission(id);
        boolean privateView=actor!=null && (actor.admin() || actor.id().equals(str(row,"owner_id")));
        return db.jdbc.queryForList("select * from submission_metadata_events where submission_id=? order by revision desc limit 50",id).stream()
            .map(event->new History(((Number)event.get("revision")).longValue(),json.read(str(event,"before_json"),State.class),
                json.read(str(event,"after_json"),State.class),names.displayName(str(event,"actor_id")),instant(event,"created_at"),privateView?str(event,"note"):null)).toList();
    }
}
