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
    private final Db db;private final Json json;private final BenchmarkService benchmarks;private final Audit audit;
    public SuiteService(Db db,Json json,BenchmarkService benchmarks,Audit audit){this.db=db;this.json=json;this.benchmarks=benchmarks;this.audit=audit;}
    public record ModelInput(@NotBlank @Pattern(regexp="[a-z0-9_-]{1,80}") String provider,@NotBlank @Size(max=160) String modelKey,@NotBlank @Size(max=160) String displayName,@NotBlank @Size(max=160) String revision) {}
    public record ModelView(String id,String provider,String modelKey,String displayName,String revision,boolean enabled) {}
    public record HarnessInput(@NotBlank @Size(max=100) String name,@NotBlank @Size(max=160) String revision,@Min(16) @Max(16000) int maxOutputTokens,@Min(1) @Max(1000000) long maxTotalTokens) {}
    public record HarnessView(String id,String name,String revision,HarnessInput configuration,String configurationHash,String executionMode) {}
    public record Member(@NotBlank @Size(max=36) String versionId,@Min(1) @Max(100) int weight) {}
    public record SuiteInput(@NotBlank @Pattern(regexp="[a-z0-9]+(?:-[a-z0-9]+)*") @Size(max=80) String slug,
        @NotBlank @Pattern(regexp="[0-9]+\\.[0-9]+\\.[0-9]+") @Size(max=40) String number,@NotBlank @Size(max=160) String title,
        @NotEmpty @Size(max=30) List<@Valid Member> members,@Min(3) @Max(100) int minimumRuns) {}
    public record SuiteView(String id,String slug,String number,String title,String status,SuiteInput definition,
        @io.swagger.v3.oas.annotations.media.Schema(nullable=true) String definitionHash,String missingPolicy) {}
    public record LeaderboardRow(String modelId,String harnessId,int runs,double meanScore,double lower95,double upper95,double coverage,String intervalMethod) {}
    public record Leaderboard(String suiteId,String definitionHash,int minimumRuns,String missingPolicy,List<LeaderboardRow> entries,String interpretation) {}
    @Transactional public ModelView model(Actor actor,ModelInput in) {actor.requireAdmin();String id=id();db.jdbc.update("insert into model_catalog values (?,?,?,?,?,true,?)",id,in.provider,in.modelKey,in.displayName,in.revision,now());audit.record(actor.id(),"MODEL_REGISTERED",id,in.revision);return model(id);}
    public ModelView model(String id){var r=db.one("select * from model_catalog where id=?",id);return new ModelView(id,str(r,"provider"),str(r,"model_key"),str(r,"display_name"),str(r,"revision"),(Boolean)r.get("enabled"));}
    public List<ModelView> models(){return db.jdbc.queryForList("select id from model_catalog order by provider,display_name").stream().map(r->model(str(r,"id"))).toList();}
    @Transactional public HarnessView harness(Actor actor,HarnessInput in){actor.requireAdmin();String id=id(),config=json.canonical(in);db.jdbc.update("insert into harness_catalog values (?,?,?,?,?,?)",id,in.name,in.revision,config,Json.hash(config),now());audit.record(actor.id(),"HARNESS_REGISTERED",id,in.revision);return harness(id);}
    public HarnessView harness(String id){var r=db.one("select * from harness_catalog where id=?",id);return new HarnessView(id,str(r,"name"),str(r,"revision"),json.read(str(r,"configuration_json"),HarnessInput.class),str(r,"configuration_hash"),"SINGLE_RESPONSE_NO_TOOLS_V1");}
    public List<HarnessView> harnesses(){return db.jdbc.queryForList("select id from harness_catalog order by name,revision").stream().map(r->harness(str(r,"id"))).toList();}
    @Transactional public SuiteView create(Actor actor,SuiteInput in){
        actor.requireAdmin();if(new HashSet<>(in.members.stream().map(Member::versionId).toList()).size()!=in.members.size()) throw ApiException.bad("Duplicate suite members");
        for(var member:in.members){var v=benchmarks.published(member.versionId);if(benchmarks.spec(v).kind()==BenchmarkSpec.Kind.EXTERNAL_INDEX) throw ApiException.bad("Suite members must be runnable");}
        String id=id();db.jdbc.update("insert into benchmark_suites values (?,?,?,?,'DRAFT',?,null,?)",id,in.slug,in.number,in.title,json.write(in),now());audit.record(actor.id(),"SUITE_CREATED",id,"");return detail(id,actor);
    }
    @Transactional public SuiteView publish(Actor actor,String id){
        actor.requireAdmin();var r=db.one("select * from benchmark_suites where id=? for update",id);
        if(!str(r,"status").equals("DRAFT")) throw ApiException.conflict("Suite is already frozen");var definition=json.read(str(r,"definition_json"),SuiteInput.class);
        var manifests=definition.members.stream().map(m->Map.of("versionId",m.versionId,"manifestHash",benchmarks.published(m.versionId).manifestHash,"weight",m.weight)).toList();
        String hash=Json.hash(json.canonical(Map.of("definition",definition,"manifests",manifests,"missingPolicy","ZERO_ALL_STARTED_RUNS_V1")));
        db.jdbc.update("update benchmark_suites set status='PUBLISHED',definition_hash=? where id=?",hash,id);audit.record(actor.id(),"SUITE_PUBLISHED",id,hash);return detail(id,actor);
    }
    public SuiteView detail(String id,Actor actor){var r=db.one("select * from benchmark_suites where id=?",id);if(!str(r,"status").equals("PUBLISHED") && (actor==null || !actor.admin())) throw ApiException.missing();return new SuiteView(id,str(r,"slug"),str(r,"number"),str(r,"title"),str(r,"status"),json.read(str(r,"definition_json"),SuiteInput.class),str(r,"definition_hash"),"ZERO_ALL_STARTED_RUNS_V1");}
    public PageResult<SuiteView> list(int page,int size){int start=offset(page,size);long count=db.jdbc.queryForObject("select count(*) from benchmark_suites where status='PUBLISHED'",Long.class);return new PageResult<>(db.jdbc.queryForList("select id from benchmark_suites where status='PUBLISHED' order by created_at desc,id limit ? offset ?",size,start).stream().map(r->detail(str(r,"id"),null)).toList(),page,size,count,(int)((count+size-1)/size));}
    public Leaderboard leaderboard(String id){
        var suite=detail(id,null);for(var m:suite.definition.members) benchmarks.published(m.versionId);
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
