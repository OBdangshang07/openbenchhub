package io.openbenchhub.controlled;

import io.openbenchhub.auth.Actor;
import io.openbenchhub.benchmark.*;
import io.openbenchhub.common.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.*;
import java.time.Instant;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static io.openbenchhub.common.Db.*;

@Service
public class SuiteService {
    @org.springframework.beans.factory.annotation.Autowired private io.openbenchhub.auth.OperationPolicy policy;
    private final io.openbenchhub.model.ModelIdentityService identities;
    private final Db db;private final Json json;private final BenchmarkService benchmarks;private final Audit audit;
    public SuiteService(Db db,Json json,BenchmarkService benchmarks,Audit audit,io.openbenchhub.model.ModelIdentityService identities){this.db=db;this.json=json;this.benchmarks=benchmarks;this.audit=audit;this.identities=identities;}
    public record ModelInput(@NotBlank @Pattern(regexp="[a-z0-9_-]{1,80}") String provider,@NotBlank @Size(max=160) String modelKey,@NotBlank @Size(max=160) String displayName,@NotBlank @Size(max=160) String revision) {}
    public record ModelView(String id,String provider,String modelKey,String displayName,String revision,boolean enabled,@io.swagger.v3.oas.annotations.media.Schema(nullable=true) String modelIdentityId) {}
    public record HarnessInput(@NotBlank @Size(max=100) String name,@NotBlank @Size(max=160) String revision,@Min(16) @Max(16000) int maxOutputTokens,@Min(1) @Max(1000000) long maxTotalTokens) {}
    public record HarnessView(String id,String name,String revision,HarnessInput configuration,String configurationHash,String executionMode) {}
    public record Member(@NotBlank @Size(max=36) String versionId,@Min(1) @Max(100) int weight) {}
    public record SuiteInput(@Pattern(regexp="[a-z0-9]+(?:-[a-z0-9]+)*") @Size(max=80)
        @io.swagger.v3.oas.annotations.media.Schema(nullable=true,requiredMode=io.swagger.v3.oas.annotations.media.Schema.RequiredMode.NOT_REQUIRED) String slug,
        @NotBlank @Pattern(regexp="[0-9]+\\.[0-9]+\\.[0-9]+") @Size(max=40)
        @io.swagger.v3.oas.annotations.media.Schema(requiredMode=io.swagger.v3.oas.annotations.media.Schema.RequiredMode.NOT_REQUIRED,defaultValue="1.0.0") String number,
        @NotBlank @Size(max=160) String title,
        @NotEmpty @Size(max=100) List<@Valid Member> members,
        @NotNull @Min(3) @Max(100)
        @io.swagger.v3.oas.annotations.media.Schema(requiredMode=io.swagger.v3.oas.annotations.media.Schema.RequiredMode.NOT_REQUIRED,defaultValue="3") Integer minimumRuns,
        @Size(max=4000) @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_EMPTY)
        @io.swagger.v3.oas.annotations.media.Schema(requiredMode=io.swagger.v3.oas.annotations.media.Schema.RequiredMode.NOT_REQUIRED) String description,
        @NotNull @com.fasterxml.jackson.annotation.JsonInclude(value=com.fasterxml.jackson.annotation.JsonInclude.Include.CUSTOM,valueFilter=EnabledRankingFilter.class)
        @io.swagger.v3.oas.annotations.media.Schema(requiredMode=io.swagger.v3.oas.annotations.media.Schema.RequiredMode.NOT_REQUIRED,defaultValue="true") Boolean rankingEnabled) {
        public SuiteInput {
            slug = slug == null || slug.isBlank() ? null : slug;
            number = number == null || number.isBlank() ? "1.0.0" : number;
            minimumRuns = minimumRuns == null ? 3 : minimumRuns;
            description = description == null ? "" : description;
            rankingEnabled = rankingEnabled == null ? true : rankingEnabled;
        }
        public SuiteInput(String slug,String number,String title,List<Member> members,int minimumRuns) {
            this(slug,number,title,members,minimumRuns,"",true);
        }
    }
    /** Older Agent clients compare definitions exactly, so default additions stay implicit on the wire. */
    public static final class EnabledRankingFilter {
        @Override public boolean equals(Object value){return Boolean.TRUE.equals(value);}
        @Override public int hashCode(){return Boolean.TRUE.hashCode();}
    }
    public record SuiteView(String id,String slug,String number,String title,String status,SuiteInput definition,
        @io.swagger.v3.oas.annotations.media.Schema(nullable=true) String definitionHash,String missingPolicy,
        long revision,boolean authoredByMe,@io.swagger.v3.oas.annotations.media.Schema(nullable=true) String reviewNote,List<SuiteMemberView> members) {}
    public record SuiteMemberView(String versionId,String benchmarkId,String slug,String number,String title,String category,String kind,boolean available,int weight) {}
    public record SuiteUpdate(@NotNull @Valid SuiteInput definition,@Min(0) long revision) {}
    public record SuiteReview(boolean approve,@Size(max=2000) String note) {
        public SuiteReview { note=note==null?"":note.strip(); }
    }
    public record LeaderboardRow(String modelId,String harnessId,int runs,double meanScore,double lower95,double upper95,double coverage,String intervalMethod) {}
    public record Leaderboard(String suiteId,String definitionHash,int minimumRuns,String missingPolicy,List<LeaderboardRow> entries,String interpretation) {}
    @Transactional public ModelView model(Actor actor,ModelInput in) {
        policy.active(actor);actor.requireAdmin();String id=id();var identity=identities.create(actor,new io.openbenchhub.model.ModelIdentityService.Input(io.openbenchhub.model.ModelIdentityService.catalogName(in.displayName,in.revision),in.provider,in.revision,"","Controlled execution catalog",null,"CONFIRMED","Administrator registered a fixed execution configuration"));db.jdbc.update("insert into model_catalog(id,provider,model_key,display_name,revision,enabled,created_at,model_identity_id) values (?,?,?,?,?,true,?,?)",id,in.provider,in.modelKey,in.displayName,in.revision,now(),identity.id());audit.record(actor.id(),"MODEL_REGISTERED",id,in.revision);return model(id);}
    public ModelView model(String id){var r=db.one("select * from model_catalog where id=?",id);String identity=str(r,"model_identity_id");return new ModelView(id,str(r,"provider"),str(r,"model_key"),str(r,"display_name"),str(r,"revision"),(Boolean)r.get("enabled"),identity==null?null:identities.canonical(identity).id());}
    public List<ModelView> models(){return db.jdbc.queryForList("select id from model_catalog order by provider,display_name").stream().map(r->model(str(r,"id"))).toList();}
    @Transactional public HarnessView harness(Actor actor,HarnessInput in){
        policy.active(actor);actor.requireAdmin();String id=id(),config=json.canonical(in);db.jdbc.update("insert into harness_catalog values (?,?,?,?,?,?)",id,in.name,in.revision,config,Json.hash(config),now());audit.record(actor.id(),"HARNESS_REGISTERED",id,in.revision);return harness(id);}
    public HarnessView harness(String id){var r=db.one("select * from harness_catalog where id=?",id);return new HarnessView(id,str(r,"name"),str(r,"revision"),json.read(str(r,"configuration_json"),HarnessInput.class),str(r,"configuration_hash"),"SINGLE_RESPONSE_NO_TOOLS_V1");}
    public List<HarnessView> harnesses(){return db.jdbc.queryForList("select id from harness_catalog order by name,revision").stream().map(r->harness(str(r,"id"))).toList();}
    @Transactional public SuiteView create(Actor actor,SuiteInput in){
        policy.active(actor);
        policy.consume(actor,io.openbenchhub.auth.OperationPolicy.Operation.SUITE_CREATE,1);
        actor.requireScope(io.openbenchhub.auth.AgentPermissions.SUITE);
        if(in.slug==null)in=new SuiteInput("set-"+id().replace("-",""),in.number,in.title,in.members,in.minimumRuns,in.description,in.rankingEnabled);
        validateMembers(in);
        db.jdbc.update("insert into suite_owners(slug,owner_id) values (?,?) on duplicate key update slug=slug",in.slug,actor.id());
        var family=db.one("select * from suite_owners where slug=? for update",in.slug);requireOwner(actor,str(family,"owner_id"));
        if(db.jdbc.queryForObject("select count(*) from benchmark_suites where slug=? and number=?",Integer.class,in.slug,in.number)>0) throw ApiException.conflict("This collection version already exists; choose a new version number");
        String id=id();db.jdbc.update("insert into benchmark_suites(id,slug,number,title,status,definition_json,definition_hash,created_at) values (?,?,?,?,'DRAFT',?,null,?)",id,in.slug,in.number,in.title,json.write(in),now());audit.record(actor.id(),"SUITE_CREATED",id,"");return detail(id,actor);
    }
    @Transactional public SuiteView publish(Actor actor,String id){
        policy.active(actor);
        actor.requireAdmin();var r=db.one("select * from benchmark_suites where id=? for update",id);
        if(!Set.of("DRAFT","IN_REVIEW").contains(str(r,"status"))) throw ApiException.conflict("Suite is already frozen or not ready for review");var definition=json.read(str(r,"definition_json"),SuiteInput.class);
        validateMembers(definition);
        var manifests=definition.members.stream().map(m->Map.of("versionId",m.versionId,"manifestHash",benchmarks.published(m.versionId).manifestHash,"weight",m.weight)).toList();
        String hash=Json.hash(json.canonical(Map.of("definition",definition,"manifests",manifests,"missingPolicy",missingPolicy(definition))));
        db.jdbc.update("update benchmark_suites set status='PUBLISHED',definition_hash=?,revision=revision+1 where id=?",hash,id);audit.record(actor.id(),"SUITE_PUBLISHED",id,hash);return detail(id,actor);
    }
    private void requireOwner(Actor actor,String owner){if(owner==null)actor.requireAdmin();else actor.requireOwner(owner);}
    private Map<String,Object> owned(Actor actor,String id) {
        var row=db.one("select s.*,o.owner_id from benchmark_suites s join suite_owners o on o.slug=s.slug where s.id=? for update",id);
        requireOwner(actor,str(row,"owner_id"));return row;
    }
    private void validateMembers(SuiteInput in) {
        var families=new HashSet<String>();
        var versions=new HashSet<String>();
        for(var member:in.members){
            var v=benchmarks.published(member.versionId);
            if(!versions.add(v.id))throw ApiException.bad("同一测试版本只能加入一次。");
            if(in.rankingEnabled && benchmarks.spec(v).kind()==BenchmarkSpec.Kind.EXTERNAL_INDEX)throw ApiException.bad("外部索引可加入基准集，启用综合排行榜时请先完成测试适配。");
            if(in.rankingEnabled && !families.add(v.benchmarkId))throw ApiException.bad("启用综合排行榜时，同一基准只能选择一个固定版本。");
        }
    }
    private String missingPolicy(SuiteInput definition){return definition.rankingEnabled?"ZERO_ALL_STARTED_RUNS_V1":"COLLECTION_ONLY_V1";}
    public SuiteView rankingSuite(String id){var suite=detail(id,null);if(!suite.definition.rankingEnabled)throw ApiException.bad("这个基准集尚未启用综合排行榜。");return suite;}
    @Transactional public void withdraw(Actor actor,String id,BenchmarkService.Note input){
        policy.active(actor);actor.requireAdmin();var row=db.one("select status from benchmark_suites where id=? for update",id);
        if(!str(row,"status").equals("PUBLISHED"))throw ApiException.conflict("只有已发布基准集可以下架。");
        db.jdbc.update("update benchmark_suites set status='WITHDRAWN',revision=revision+1 where id=?",id);
        audit.record(actor.id(),"SUITE_WITHDRAWN",id,input.note());
    }
    @Transactional public SuiteView update(Actor actor,String id,SuiteUpdate input) {
        policy.active(actor);
        actor.requireScope(io.openbenchhub.auth.AgentPermissions.SUITE);
        var row=owned(actor,id);var in=input.definition;
        if(!Set.of("DRAFT","REJECTED").contains(str(row,"status")))throw ApiException.conflict("Only draft or rejected collections can be edited; publish changes as a new version");
        if(((Number)row.get("revision")).longValue()!=input.revision)throw ApiException.conflict("Collection was changed; reload before editing");
        if(!Objects.equals(in.slug,str(row,"slug")) || !in.number.equals(str(row,"number")))throw ApiException.bad("Collection slug and version are immutable");
        validateMembers(in);db.jdbc.update("update benchmark_suites set title=?,definition_json=?,status='DRAFT',revision=revision+1 where id=?",in.title,json.write(in),id);
        audit.record(actor.id(),"SUITE_UPDATED",id,"");return detail(id,actor);
    }
    @Transactional public SuiteView requestReview(Actor actor,String id) {
        policy.active(actor);
        actor.requireScope(io.openbenchhub.auth.AgentPermissions.SUITE);
        var row=owned(actor,id);if(!Set.of("DRAFT","REJECTED").contains(str(row,"status")))throw ApiException.conflict("Collection is not editable");
        validateMembers(json.read(str(row,"definition_json"),SuiteInput.class));db.jdbc.update("update benchmark_suites set status='IN_REVIEW',revision=revision+1 where id=?",id);
        audit.record(actor.id(),"SUITE_REVIEW_REQUESTED",id,"");return detail(id,actor);
    }
    @Transactional public SuiteView review(Actor actor,String id,SuiteReview input) {
        policy.active(actor);
        actor.requireAdmin();var row=db.one("select * from benchmark_suites where id=? for update",id);
        if(!str(row,"status").equals("IN_REVIEW"))throw ApiException.conflict("Collection is not awaiting review");
        if(!input.approve && input.note.isBlank())throw ApiException.bad("退回修改时请填写原因。");
        db.jdbc.update("update benchmark_suites set review_note=? where id=?",input.note,id);
        if(input.approve)return publish(actor,id);
        db.jdbc.update("update benchmark_suites set status='REJECTED',revision=revision+1 where id=?",id);audit.record(actor.id(),"SUITE_REJECTED",id,input.note);return detail(id,actor);
    }
    public PageResult<SuiteView> mine(Actor actor,int page,int size){return managementList(actor,false,"",page,size);}
    public PageResult<SuiteView> reviewQueue(Actor actor,String status,int page,int size){actor.requireAdmin();if(!Set.of("ALL","DRAFT","IN_REVIEW","REJECTED","PUBLISHED","WITHDRAWN").contains(status))throw ApiException.bad("Invalid collection status");return managementList(actor,true,status,page,size);}
    private PageResult<SuiteView> managementList(Actor actor,boolean admin,String status,int page,int size) {
        int start=offset(page,size);
        String where=admin?(status.equals("ALL")?"1=1":"s.status=?"):"o.owner_id=?";
        var parameters=new ArrayList<Object>();
        if(!admin)parameters.add(actor.id());else if(!status.equals("ALL"))parameters.add(status);
        String from=" from benchmark_suites s join suite_owners o on o.slug=s.slug where "+where;
        long count=db.jdbc.queryForObject("select count(*)"+from,Long.class,parameters.toArray());
        parameters.add(size);parameters.add(start);
        var items=db.jdbc.queryForList("select s.id"+from+" order by s.created_at desc,s.id limit ? offset ?",parameters.toArray()).stream().map(r->detail(str(r,"id"),actor)).toList();
        return new PageResult<>(items,page,size,count,(int)((count+size-1)/size));
    }
    public List<SuiteView> history(String id,Actor actor) {
        var current=detail(id,actor);String owner=str(db.one("select owner_id from suite_owners where slug=?",current.slug),"owner_id");
        boolean privateView=actor!=null && (actor.admin() || actor.id().equals(owner));
        return db.jdbc.queryForList("select id from benchmark_suites where slug=?"+(privateView?"":" and status='PUBLISHED'")+" order by created_at desc,id",current.slug).stream().map(r->detail(str(r,"id"),actor)).toList();
    }
    public String resolveCollectionId(String id){var links=db.jdbc.queryForList("select suite_id from collection_suite_links where collection_id=?",String.class,id);return links.isEmpty()?id:links.getFirst();}
    public SuiteView detail(String id,Actor actor){var r=db.one("select s.*,o.owner_id from benchmark_suites s join suite_owners o on o.slug=s.slug where s.id=?",id);boolean mine=actor!=null&&actor.id().equals(str(r,"owner_id"));boolean privateView=actor!=null&&(actor.admin()||mine);if(!str(r,"status").equals("PUBLISHED") && !privateView) throw ApiException.missing();var definition=json.read(str(r,"definition_json"),SuiteInput.class);return new SuiteView(id,str(r,"slug"),str(r,"number"),str(r,"title"),str(r,"status"),definition,str(r,"definition_hash"),missingPolicy(definition),((Number)r.get("revision")).longValue(),mine,privateView?str(r,"review_note"):null,memberViews(definition,actor));}
    private List<SuiteMemberView> memberViews(SuiteInput definition,Actor actor){
        if(definition.members.isEmpty())return List.of();
        Object[] ids=definition.members.stream().map(Member::versionId).toArray();
        var rows=db.jdbc.queryForList("select v.id,v.benchmark_id,v.number,v.title,v.category,v.kind,v.status,b.slug,b.active,b.owner_id from benchmark_versions v join benchmarks b on b.id=v.benchmark_id where v.id in ("+String.join(",",Collections.nCopies(ids.length,"?"))+")",ids);
        var index=new HashMap<String,Map<String,Object>>();rows.forEach(row->index.put(str(row,"id"),row));
        return definition.members.stream().map(member->{
            var row=index.get(member.versionId);
            boolean readable=row!=null && ((str(row,"status").equals("PUBLISHED") && Boolean.TRUE.equals(row.get("active"))) || (actor!=null && (actor.admin() || actor.id().equals(str(row,"owner_id")))));
            return readable?new SuiteMemberView(member.versionId,str(row,"benchmark_id"),str(row,"slug"),str(row,"number"),str(row,"title"),str(row,"category"),str(row,"kind"),true,member.weight):new SuiteMemberView(member.versionId,"","","","测试已下架或不可访问","","",false,member.weight);
        }).toList();
    }
    public PageResult<SuiteView> list(int page,int size){int start=offset(page,size);long count=db.jdbc.queryForObject("select count(*) from benchmark_suites where status='PUBLISHED'",Long.class);return new PageResult<>(db.jdbc.queryForList("select id from benchmark_suites where status='PUBLISHED' order by created_at desc,id limit ? offset ?",size,start).stream().map(r->detail(str(r,"id"),null)).toList(),page,size,count,(int)((count+size-1)/size));}
    public Leaderboard leaderboard(String id){
        var suite=rankingSuite(id);for(var m:suite.definition.members) benchmarks.published(m.versionId);
        // Never select a user's best run. Every started terminal run is part of the declared population.
        var rows=db.jdbc.queryForList("select r.* from controlled_runs r where suite_id=? and status in ('COMPLETED','FAILED','CANCELLED') and exists(select 1 from controlled_run_items i where i.run_id=r.id and i.started_at is not null) order by r.created_at,r.id",id);
        Map<String,List<double[]>> groups=new TreeMap<>();
        for(var r:rows){
            double score=0,covered=0,total=suite.definition.members.stream().mapToInt(Member::weight).sum();boolean awaiting=false;
            for(var member:suite.definition.members){
                var items=db.jdbc.queryForList("select i.*,s.status as artifact_status,s.provenance,s.leaderboard_eligibility from controlled_run_items i left join submissions s on s.id=i.submission_id where i.run_id=? and i.version_id=?",str(r,"id"),member.versionId);
                if(items.isEmpty()) continue;var item=items.getFirst();String submission=str(item,"submission_id");
                if(submission==null || !"SEALED".equals(str(item,"artifact_status")) || !"PLATFORM_CONTROLLED".equals(str(item,"provenance")))continue;
                String mode=benchmarks.spec(benchmarks.published(member.versionId)).evaluation().mode().name();
                String method=switch(mode){case "NUMERIC_EXACT"->"NUMERIC_SCALAR_V1";case "MATH_STRUCTURED"->"MATH_STRUCTURED_V1";case "HUMAN_RUBRIC"->"HUMAN_RUBRIC_V1";case "HIDDEN_TESTS","HTTP_TESTS"->mode+"_V1";default->"UNRANKED";};
                var evaluations=db.jdbc.queryForList("select e.score,e.status from evaluations e where submission_id=? and method=? and not exists(select 1 from evaluations n where n.supersedes_id=e.id)",submission,method);
                if(evaluations.isEmpty()){awaiting=true;continue;}
                var scores=evaluations.stream().filter(e->e.get("score")!=null).mapToDouble(e->((Number)e.get("score")).doubleValue()).toArray();
                if(scores.length>0){score+=Arrays.stream(scores).average().orElse(0)*member.weight;covered+=member.weight;}
            }
            if(awaiting) continue; // Unfinished grading is neither a zero nor a completed experiment.
            groups.computeIfAbsent(str(r,"model_id")+":"+str(r,"harness_id"),k->new ArrayList<>()).add(new double[]{score/total,covered/total});
        }
        var result=new ArrayList<LeaderboardRow>();
        for(var g:groups.entrySet()){
            int n=g.getValue().size();if(n<suite.definition.minimumRuns)continue;String[] key=g.getKey().split(":");double mean=g.getValue().stream().mapToDouble(a->a[0]).average().orElse(0),coverage=g.getValue().stream().mapToDouble(a->a[1]).average().orElse(0);
            // Hoeffding's finite-sample interval uses independent bounded run scores, not correlated votes.
            double radius=100*Math.sqrt(Math.log(40.0)/(2*n));
            result.add(new LeaderboardRow(key[0],key[1],n,mean,Math.max(0,mean-radius),Math.min(100,mean+radius),coverage,"HOEFFDING_95_INDEPENDENT_RUNS"));
        }
        result.sort(Comparator.comparingDouble(LeaderboardRow::meanScore).reversed());
        return new Leaderboard(id,suite.definitionHash,suite.definition.minimumRuns,"ZERO_ALL_STARTED_RUNS_V1",result,"Fixed suite and fixed harness; all started terminal runs, failed/missing outputs score zero. Bounds assume independent runs and do not establish universal model superiority.");
    }
}
