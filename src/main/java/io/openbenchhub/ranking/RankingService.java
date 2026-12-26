package io.openbenchhub.ranking;

import io.openbenchhub.auth.Actor;
import io.openbenchhub.benchmark.*;
import io.openbenchhub.common.*;
import io.openbenchhub.controlled.SuiteService;
import io.openbenchhub.submission.RunConfig;
import io.openbenchhub.model.ModelIdentityService;
import io.swagger.v3.oas.annotations.media.Schema;
import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.validation.constraints.*;
import java.time.Instant;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import static io.openbenchhub.common.Db.*;

/** Read-only statistics over immutable artifacts; no model execution or inferred model identity. */
@Service
@Transactional(readOnly=true, isolation=Isolation.REPEATABLE_READ)
public class RankingService {
    public enum Track { COMMUNITY, PLATFORM }
    public static final String POLICY="THREE_LEVEL_IDENTITY_V2";
    private final ModelIdentityService models;
    private final Db db; private final Json json; private final BenchmarkService benchmarks; private final SuiteService suites; private final Audit audit;
    private final RankingReadCache cache;
    public RankingService(Db db,Json json,BenchmarkService benchmarks,SuiteService suites,Audit audit,ModelIdentityService models,RankingReadCache cache){this.db=db;this.json=json;this.benchmarks=benchmarks;this.suites=suites;this.audit=audit;this.models=models;this.cache=cache;}
    public record Identity(String key,String provider,String model,String harness,String harnessVersion,
        @Schema(nullable=true) Integer attempts,@Schema(nullable=true) Boolean networkUsed,
        @Schema(nullable=true) String modelIdentityId,@Schema(nullable=true) String modelStatus,@Schema(nullable=true) String profileUrl,
        @JsonInclude(JsonInclude.Include.NON_NULL) @Schema(nullable=true) String reasoningEffort) {
        public Identity(String key,String provider,String model,String harness,String harnessVersion,Integer attempts,
                Boolean networkUsed,String modelIdentityId,String modelStatus,String profileUrl) {
            this(key,provider,model,harness,harnessVersion,attempts,networkUsed,modelIdentityId,modelStatus,profileUrl,null);
        }
    }
    public record Member(String versionId,String slug,String number,String title,String category,int weight,String manifestHash,String method) {}
    public record Part(String versionId,@Schema(nullable=true) Double score,int samples,int artifacts,int pending,String status) {}
    public record Domain(String category,@Schema(nullable=true) Double score,int covered,int total) {}
    public record Row(Identity identity,@Schema(nullable=true) Integer rank,@Schema(nullable=true) Double score,
        double coverage,String status,List<Part> parts,List<Domain> domains) {}
    public record Board(String scope,String id,Track track,String policy,int minimumSamples,String sampleUnit,
        List<Member> members,List<Row> entries,boolean valid,String explanation) {}
    public record PoolInput(@NotBlank @Pattern(regexp="[a-z0-9]+(?:[-_][a-z0-9]+)*") @Size(max=120) String duplicateGroup,@NotBlank @Size(max=2000) String note) {}
    public record PoolMember(String versionId,String slug,String number,String title,String category,String status,String duplicateGroup,String note) {}
    public record PublishInput(@NotBlank @Size(max=160) String title,@Min(3) @Max(100) int minimumSamples) {}
    public record Snapshot(String id,String title,Instant createdAt,String definitionHash,boolean valid,String reason) {}
    public record Global(@Schema(nullable=true) Snapshot snapshot,Board board) {}
    public record Preview(Board community,Board platform) {}
    private record Evidence(Set<String> versions,Set<String> submissions,Set<String> evaluations,Set<String> votes) {
        Evidence(){this(new TreeSet<>(),new TreeSet<>(),new TreeSet<>(),new TreeSet<>());}
    }
    private record Result(Board board,Evidence evidence,Map<String,Set<String>> samples,Map<String,Integer> comparisons) {}
    record LiveVersion(Board board,Map<String,Set<String>> samples,Map<String,Integer> comparisons) {}
    private record Artifact(String id,String owner,String version,Identity identity) {}
    private static final class Stats {
        final Identity identity; final Map<String,List<Double>> scores=new TreeMap<>(); final Set<String> voters=new HashSet<>();
        int artifacts,pending; Double pairScore; boolean connected;
        Stats(Identity identity){this.identity=identity;}
        void add(String sample,double score){scores.computeIfAbsent(sample,k->new ArrayList<>()).add(score);}
    }
    private String normalized(String s){return s == null ? "" : s.strip().replaceAll("\\s+"," ").toLowerCase(Locale.ROOT);}
    public Identity identity(RunConfig run,ModelIdentityService.ModelIdentityView model){var fields=new ArrayList<>(List.of(normalized(run.provider()),model==null?normalized(run.model()):model.id(),normalized(run.harness()),normalized(run.harnessVersion()),String.valueOf(run.attempts()),String.valueOf(run.networkUsed())));if(run.reasoningEffort()!=null)fields.add(normalized(run.reasoningEffort()));return new Identity(Json.hash(json.canonical(fields)),fields.get(0),model==null?normalized(run.model()):model.displayName(),fields.get(2),fields.get(3),run.attempts(),run.networkUsed(),model==null?null:model.id(),model==null?"PENDING":model.status(),model==null?null:model.detailUrl(),run.reasoningEffort());}
    public Identity platform(Map<String,Object> row,ModelIdentityService.ModelIdentityView model){String key=str(row,"model_id")+":"+str(row,"harness_id");return new Identity(key,str(row,"provider"),model==null?str(row,"display_name")+" · "+str(row,"model_revision"):model.displayName(),str(row,"harness_name"),str(row,"harness_revision"),1,false,model==null?null:model.id(),model==null?"PENDING":model.status(),model==null?null:model.detailUrl());}
    private boolean inRules(RunConfig run,BenchmarkSpec spec){return run.comparable(spec);}
    private String method(BenchmarkSpec spec){return switch(spec.evaluation().mode()){case NUMERIC_EXACT->"NUMERIC_SCALAR_V1";case MATH_STRUCTURED->"MATH_STRUCTURED_V1";case IMAGE_ANSWERS->"IMAGE_ANSWERS_V1";case HUMAN_RUBRIC->"HUMAN_RUBRIC_V1";case HIDDEN_TESTS->"HIDDEN_TESTS_V1";case HTTP_TESTS->"HTTP_TESTS_V1";case HUMAN_PAIRWISE->"BRADLEY_TERRY_V1";};}
    private Member member(String id,int weight){var v=benchmarks.published(id);var spec=benchmarks.spec(v);if(spec.kind()==BenchmarkSpec.Kind.EXTERNAL_INDEX)throw ApiException.bad("External indexes do not have executable rankings");String slug=str(db.one("select slug from benchmarks where id=?",v.benchmarkId),"slug");return new Member(id,slug,v.number,spec.title(),spec.category().name(),weight,v.manifestHash,method(spec));}
    public Member descriptor(String id,int weight){return member(id,weight);}
    private static String slots(int n){return String.join(",",Collections.nCopies(n,"?"));}
    private Stats stats(Map<String,Map<String,Stats>> data,Artifact a){return data.get(a.version).computeIfAbsent(a.identity.key,k->new Stats(a.identity));}
    public Board version(String id,Track track){return cache.get("rule-version",Board.class,()->calculate("VERSION",id,track,List.of(member(id,1)),3).board,id,track);}
    LiveVersion liveVersion(String id,Track track,int minimum){var result=calculate("VERSION",id,track,List.of(member(id,1)),minimum);return new LiveVersion(result.board,result.samples,result.comparisons);}
    public Board suite(String id,Track track){return cache.get("rule-suite",Board.class,()->{var suite=suites.rankingSuite(id);return calculate("SUITE",id,track,suite.definition().members().stream().map(m->member(m.versionId(),m.weight())).toList(),suite.definition().minimumRuns()).board;},id,track);}
    public Board versions(List<String> ids,Track track){return cache.get("rule-results",Board.class,()->calculate("RESULTS","results",track,ids.stream().map(id->member(id,1)).toList(),3).board,ids,track);}

    private Result calculate(String scope,String id,Track track,List<Member> members,int minimum){
        var evidence=new Evidence();var data=new LinkedHashMap<String,Map<String,Stats>>();var specs=new HashMap<String,BenchmarkSpec>();var byId=new HashMap<String,Member>();
        for(var m:members){data.put(m.versionId,new TreeMap<>());specs.put(m.versionId,benchmarks.spec(benchmarks.published(m.versionId)));byId.put(m.versionId,m);evidence.versions.add(m.versionId);}
        if(members.isEmpty())return new Result(board(scope,id,track,members,minimum,List.of()),evidence,Map.of(),Map.of());
        Object[] ids=members.stream().map(Member::versionId).toArray();String where=slots(ids.length);
        var artifacts=new HashMap<String,Artifact>();
        var modelIndex=models.canonicalIndex();
        if(track==Track.COMMUNITY){
            for(var s:db.jdbc.queryForList("select s.id,s.owner_id,s.version_id,s.run_config_json,a.model_identity_id from effective_submissions s left join submission_model_assignments a on a.submission_id=s.id where version_id in ("+where+") and status='SEALED' and provenance='SELF_REPORTED' and s.model_rank_eligible=true",ids)){
                String v=str(s,"version_id");var run=json.read(str(s,"run_config_json"),RunConfig.class);if(!inRules(run,specs.get(v)))continue;
                var a=new Artifact(str(s,"id"),str(s,"owner_id"),v,identity(run,modelIndex.get(str(s,"model_identity_id"))));artifacts.put(a.id,a);stats(data,a).artifacts++;evidence.submissions.add(a.id);
            }
        }else{
            String sql="select i.*,r.model_id,r.harness_id,m.model_identity_id,m.provider,m.display_name,m.revision model_revision,h.name harness_name,h.revision harness_revision,s.status artifact_status,s.provenance,s.leaderboard_eligibility,s.run_config_json from controlled_run_items i join controlled_runs r on r.id=i.run_id join model_catalog m on m.id=r.model_id join harness_catalog h on h.id=r.harness_id left join effective_submissions s on s.id=i.submission_id where i.version_id in ("+where+") and i.started_at is not null";
            for(var r:db.jdbc.queryForList(sql,ids)){
                String v=str(r,"version_id"),submission=str(r,"submission_id");var identity=platform(r,modelIndex.get(str(r,"model_identity_id")));var a=new Artifact(submission==null?str(r,"id"):submission,str(r,"id"),v,identity);var group=stats(data,a);
                if(Set.of("FAILED","CANCELLED").contains(str(r,"status")) && submission==null){if(!byId.get(v).method.equals("BRADLEY_TERRY_V1"))group.add(a.owner,0);else group.pending++;continue;}
                if(submission==null){group.pending++;continue;}
                if(!"SEALED".equals(str(r,"artifact_status")) || !"PLATFORM_CONTROLLED".equals(str(r,"provenance")) || !"SUITE_CANDIDATE".equals(str(r,"leaderboard_eligibility")))continue;
                if(!inRules(json.read(str(r,"run_config_json"),RunConfig.class),specs.get(v)))continue;
                artifacts.put(a.id,a);group.artifacts++;evidence.submissions.add(a.id);
            }
        }
        var scored=new HashMap<String,List<Double>>();
        for(var e:db.jdbc.queryForList("select e.id,e.submission_id,e.method,e.status,e.score from evaluations e where e.version_id in ("+where+") and not exists(select 1 from evaluations n where n.supersedes_id=e.id)",ids)){
            var a=artifacts.get(str(e,"submission_id"));if(a==null || !byId.get(a.version).method.equals(str(e,"method")))continue;
            // Include current unverifiable records in provenance so subsequent corrections invalidate snapshots.
            evidence.evaluations.add(str(e,"id"));
            if(e.get("score")!=null && !"UNVERIFIABLE".equals(str(e,"status")) && (!"IMAGE_ANSWERS_V1".equals(str(e,"method"))||"COMPLETED".equals(str(e,"status"))))scored.computeIfAbsent(a.id,k->new ArrayList<>()).add(((Number)e.get("score")).doubleValue());
        }
        for(var a:artifacts.values()){
            if(byId.get(a.version).method.equals("BRADLEY_TERRY_V1"))continue;
            var scores=scored.get(a.id);if(scores==null || scores.isEmpty())stats(data,a).pending++;else stats(data,a).add(a.owner,scores.stream().mapToDouble(Double::doubleValue).average().orElseThrow());
        }
        var votes=new HashMap<String,Map<String,List<Double>>>();var comparisons=new HashMap<String,Integer>();
        for(var v:db.jdbc.queryForList("select p.id,p.left_id,p.right_id,p.user_id,p.choice from blind_pairs p join user_accounts voter on voter.id=p.user_id and voter.disabled=false and voter.votes_excluded=false where p.version_id in ("+where+") and p.ranking_eligible=true and p.choice in ('LEFT','RIGHT','TIE')",ids)){
            var left=artifacts.get(str(v,"left_id"));var right=artifacts.get(str(v,"right_id"));
            if(left==null || right==null || left.identity.key.equals(right.identity.key) || !byId.get(left.version).method.equals("BRADLEY_TERRY_V1"))continue;
            boolean forward=left.identity.key.compareTo(right.identity.key)<0;String a=forward?left.identity.key:right.identity.key,b=forward?right.identity.key:left.identity.key;
            String choice=str(v,"choice");double outcome=choice.equals("TIE")?.5:choice.equals("LEFT")?1:0;if(!forward)outcome=1-outcome;
            String voter=str(v,"user_id");votes.computeIfAbsent(left.version,k->new TreeMap<>()).computeIfAbsent(a+"|"+b+"|"+voter,k->new ArrayList<>()).add(outcome);
            stats(data,left).voters.add(voter);stats(data,right).voters.add(voter);evidence.votes.add(str(v,"id"));
            comparisons.merge(left.identity.key,1,Integer::sum);comparisons.merge(right.identity.key,1,Integer::sum);
        }
        for(var entry:votes.entrySet())pairScores(data.get(entry.getKey()),entry.getValue());
        var identities=new TreeMap<String,Identity>();data.values().forEach(groups->groups.values().forEach(g->identities.put(g.identity.key,g.identity)));
        var rows=new ArrayList<Row>();
        for(var identity:identities.values()){
            var parts=new ArrayList<Part>();double weighted=0,totalWeight=members.stream().mapToInt(Member::weight).sum();int covered=0;
            for(var m:members){var g=data.get(m.versionId).get(identity.key);boolean pair=m.method.equals("BRADLEY_TERRY_V1");Double score=g==null?null:pair?g.pairScore:g.scores.values().stream().mapToDouble(x->x.stream().mapToDouble(Double::doubleValue).average().orElseThrow()).average().stream().boxed().findFirst().orElse(null);
                int count=g==null?0:pair?g.voters.size():g.scores.size();String status=score==null?(g==null?"MISSING":"AWAITING_SCORE"):pair&&!g.connected?"DISCONNECTED":count<minimum?"INSUFFICIENT_SAMPLES":"RANKED";
                if(!"CONFIRMED".equals(identity.modelStatus) && !status.equals("MISSING"))status="UNCONFIRMED_MODEL";
                if(status.equals("RANKED")){covered++;weighted+=score*m.weight;}
                parts.add(new Part(m.versionId,score,count,g==null?0:g.artifacts,g==null?0:g.pending,status));
            }
            var domains=new ArrayList<Domain>();
            for(var category:BenchmarkSpec.Category.values()){var indices=new ArrayList<Integer>();for(int n=0;n<members.size();n++)if(members.get(n).category.equals(category.name()))indices.add(n);int done=(int)indices.stream().filter(n->parts.get(n).status.equals("RANKED")).count();Double score=indices.isEmpty()||done!=indices.size()?null:indices.stream().mapToDouble(n->parts.get(n).score).average().orElseThrow();domains.add(new Domain(category.name(),score,done,indices.size()));}
            boolean complete=covered==members.size() && (!scope.equals("GLOBAL") || domains.stream().filter(d->!d.category().equals("MULTIMODAL")||d.total()>0).allMatch(d->d.score!=null));
            Double score=complete?(scope.equals("GLOBAL")?domains.stream().filter(d->d.total()>0).mapToDouble(Domain::score).average().orElseThrow():weighted/totalWeight):null;
            rows.add(new Row(identity,null,score,(double)covered/members.size(),complete?"RANKED":"CANDIDATE",parts,domains));
        }
        rows.sort(Comparator.comparing(Row::score,Comparator.nullsLast(Comparator.reverseOrder())).thenComparing(r->r.identity.key));
        var ranked=new ArrayList<Row>();int rank=0;Double last=null;
        for(int n=0;n<rows.size();n++){var r=rows.get(n);if(r.score!=null && (last==null || Math.abs(last-r.score)>1e-9)){rank=n+1;last=r.score;}ranked.add(new Row(r.identity,r.score==null?null:rank,r.score,r.coverage,r.status,r.parts,r.domains));}
        var sampleIds=new HashMap<String,Set<String>>();
        for(var m:members)for(var g:data.get(m.versionId).values()){
            boolean pair=m.method.equals("BRADLEY_TERRY_V1");
            String prefix=pair||track==Track.COMMUNITY?"account:":"attempt:";
            var idsForModel=sampleIds.computeIfAbsent(g.identity.key,k->new HashSet<>());
            for(String sample:pair?g.voters:g.scores.keySet())idsForModel.add(prefix+sample);
        }
        return new Result(board(scope,id,track,members,minimum,ranked),evidence,sampleIds,comparisons);
    }
    private Board board(String scope,String id,Track track,List<Member> members,int minimum,List<Row> rows){return new Board(scope,id,track,POLICY,minimum,track==Track.COMMUNITY?"CONTRIBUTORS_OR_VOTERS":"STARTED_ATTEMPTS_OR_VOTERS",members,rows,true,
        "社区按贡献者等权；平台按已开始的尝试统计。盲评按独立投票者与连通比较图统计，相对分仅用于当前题目。"
        +(scope.equals("GLOBAL")?"此处是固定批次口径：每项达到最低样本才计算综合分；基础六领域等权，纳入多模态后七领域等权，缺项保持候选。":scope.equals("SUITE")?"此处是旧固定基准集口径，要求每个成员达标；自动基准集榜另按已达标成员汇总。":"此处按基准规则展示合规配置的成绩与最低样本，候选分项不代表综合名次；自动总榜另按已达标分项汇总，不要求覆盖所有领域。")
        +"社区模型身份由上传者声明，分数不提供统计显著性结论。");}
    private void pairScores(Map<String,Stats> groups,Map<String,List<Double>> votes){
        var keys=groups.keySet().stream().filter(k->!groups.get(k).voters.isEmpty()).toList();int n=keys.size();if(n<2)return;
        var index=new HashMap<String,Integer>();for(int i=0;i<n;i++)index.put(keys.get(i),i);double[][] wins=new double[n][n];boolean[][] edges=new boolean[n][n];
        for(var v:votes.entrySet()){String[] pair=v.getKey().split("\\|");int a=index.get(pair[0]),b=index.get(pair[1]);double p=v.getValue().stream().mapToDouble(Double::doubleValue).average().orElseThrow();wins[a][b]+=p;wins[b][a]+=1-p;edges[a][b]=edges[b][a]=true;}
        var seen=new HashSet<Integer>();var queue=new ArrayDeque<Integer>();queue.add(0);while(!queue.isEmpty()){int i=queue.remove();if(!seen.add(i))continue;for(int j=0;j<n;j++)if(edges[i][j]&&!seen.contains(j))queue.add(j);}boolean connected=seen.size()==n;
        for(int i=0;i<n;i++)for(int j=0;j<n;j++)if(edges[i][j])wins[i][j]+=.5;
        double[] p=new double[n];Arrays.fill(p,1);
        for(int step=0;step<300;step++){double[] next=new double[n];for(int i=0;i<n;i++){double w=0,den=0;for(int j=0;j<n;j++)if(edges[i][j]){w+=wins[i][j];den+=(wins[i][j]+wins[j][i])/(p[i]+p[j]);}next[i]=den==0?1:w/den;}double gm=Math.exp(Arrays.stream(next).map(Math::log).average().orElse(0));double delta=0;for(int i=0;i<n;i++){next[i]/=gm;delta=Math.max(delta,Math.abs(Math.log(next[i]/p[i])));}p=next;if(delta<1e-10)break;}
        for(int i=0;i<n;i++){var g=groups.get(keys.get(i));g.connected=connected;g.pairScore=100*p[i]/(1+p[i]);}
    }
    public List<PoolMember> pool(Actor actor){actor.requireAdmin();return db.jdbc.queryForList("select p.*,v.title,v.category,v.status,v.number,b.slug from ranking_pool p join benchmark_versions v on v.id=p.version_id join benchmarks b on b.id=p.benchmark_id order by v.category,b.slug").stream().map(r->new PoolMember(str(r,"version_id"),str(r,"slug"),str(r,"number"),str(r,"title"),str(r,"category"),str(r,"status"),str(r,"duplicate_group"),str(r,"note"))).toList();}
    @Transactional public void admit(Actor actor,String versionId,PoolInput input){actor.requireAdmin();member(versionId,1);var v=benchmarks.published(versionId);
        if(db.jdbc.queryForObject("select count(*) from ranking_pool where duplicate_group=? and benchmark_id<>?",Integer.class,input.duplicateGroup,v.benchmarkId)>0)throw ApiException.conflict("This duplicate group already has a representative");
        db.one("select id from benchmarks where id=? for update",v.benchmarkId);
        int updated=db.jdbc.update("update ranking_pool set version_id=?,duplicate_group=?,note=?,admitted_by=?,updated_at=? where benchmark_id=?",versionId,input.duplicateGroup,input.note,actor.id(),now(),v.benchmarkId);
        if(updated==0)db.jdbc.update("insert into ranking_pool(benchmark_id,version_id,duplicate_group,note,admitted_by,updated_at) values (?,?,?,?,?,?)",v.benchmarkId,versionId,input.duplicateGroup,input.note,actor.id(),now());audit.record(actor.id(),"RANKING_POOL_ADMITTED",versionId,input.note);}
    @Transactional public void remove(Actor actor,String versionId){actor.requireAdmin();db.jdbc.update("delete from ranking_pool where version_id=?",versionId);audit.record(actor.id(),"RANKING_POOL_REMOVED",versionId,"");}
    private List<Member> poolMembers(){return db.jdbc.queryForList("select p.version_id from ranking_pool p join benchmark_versions v on v.id=p.version_id join benchmarks b on b.id=p.benchmark_id where v.status='PUBLISHED' and b.active=true order by p.benchmark_id").stream().map(r->member(str(r,"version_id"),1)).toList();}
    public Preview preview(Actor actor,int minimum){actor.requireAdmin();if(minimum<3||minimum>100)throw ApiException.bad("Minimum samples must be 3–100");var members=poolMembers();return new Preview(calculate("GLOBAL","preview",Track.COMMUNITY,members,minimum).board,calculate("GLOBAL","preview",Track.PLATFORM,members,minimum).board);}
    @Transactional(isolation=Isolation.REPEATABLE_READ) public Snapshot publish(Actor actor,PublishInput input){actor.requireAdmin();var members=poolMembers();if(members.isEmpty())throw ApiException.bad("Admit at least one benchmark before publishing");String id=id();var community=calculate("GLOBAL",id,Track.COMMUNITY,members,input.minimumSamples);var platform=calculate("GLOBAL",id,Track.PLATFORM,members,input.minimumSamples);
        var evidence=community.evidence; evidence.versions.addAll(platform.evidence.versions);evidence.submissions.addAll(platform.evidence.submissions);evidence.evaluations.addAll(platform.evidence.evaluations);evidence.votes.addAll(platform.evidence.votes);
        String definition=json.canonical(Map.of("policy",POLICY,"identityRevision",models.revision(),"members",members,"minimumSamples",input.minimumSamples,"domainWeight","EQUAL_DECLARED_DOMAINS","domains",Arrays.stream(BenchmarkSpec.Category.values()).filter(c->c!=BenchmarkSpec.Category.MULTIMODAL||members.stream().anyMatch(m->m.category.equals("MULTIMODAL"))).map(Enum::name).toList(),"pool",pool(actor)));String hash=Json.hash(definition);
        db.jdbc.update("insert into ranking_snapshots values (?,?,?,?,?,?,?,?,?)",id,input.title,now(),actor.id(),hash,definition,json.write(community.board),json.write(platform.board),json.write(evidence));
        audit.record(actor.id(),"RANKING_SNAPSHOT_PUBLISHED",id,hash);return snapshot(db.one("select * from ranking_snapshots where id=?",id));}
    private String invalidReason(Map<String,Object> row){var evidence=json.read(str(row,"evidence_json"),Evidence.class);
        var corrections=db.jdbc.queryForList("select reason from ranking_identity_corrections where snapshot_id=? order by created_at desc,id desc limit 1",str(row,"id"));if(!corrections.isEmpty())return str(corrections.getFirst(),"reason");
        if(count("select count(*) from benchmark_versions v join benchmarks b on b.id=v.benchmark_id where (v.status<>'PUBLISHED' or b.active=false) and v.id in (",evidence.versions)>0)return "采用的基准已撤回，请等待新批次。";
        if(count("select count(*) from submissions where status<>'SEALED' and id in (",evidence.submissions)>0)return "采用的作品已隐藏，请等待新批次。";
        if(count("select count(*) from evaluations where supersedes_id in (",evidence.evaluations)>0)return "采用的评分已更正，请等待新批次。";
        if(count("select count(*) from blind_pairs p join user_accounts voter on voter.id=p.user_id where (voter.disabled=true or voter.votes_excluded=true) and p.id in (",evidence.votes)>0)return "采用的投票已被安全排除，请等待新批次。";
        return "";
    }
    private int count(String sql,Set<String> ids){return ids.isEmpty()?0:db.jdbc.queryForObject(sql+slots(ids.size())+")",Integer.class,ids.toArray());}
    private Snapshot snapshot(Map<String,Object> row){String reason=invalidReason(row);return new Snapshot(str(row,"id"),str(row,"title"),instant(row,"created_at"),str(row,"definition_hash"),reason.isEmpty(),reason);}
    public PageResult<Snapshot> snapshots(int page,int size){int start=offset(page,size);long total=db.jdbc.queryForObject("select count(*) from ranking_snapshots",Long.class);return new PageResult<>(db.jdbc.queryForList("select * from ranking_snapshots order by created_at desc,id desc limit ? offset ?",size,start).stream().map(this::snapshot).toList(),page,size,total,(int)((total+size-1)/size));}
    public Global global(Track track,String id){var rows=id==null?db.jdbc.queryForList("select * from ranking_snapshots order by created_at desc,id desc limit 1"):db.jdbc.queryForList("select * from ranking_snapshots where id=?",id);
        if(rows.isEmpty()){if(id!=null)throw ApiException.missing();return new Global(null,board("GLOBAL","unpublished",track,List.of(),3,List.of()));}
        var row=rows.getFirst();var meta=snapshot(row);var board=json.read(str(row,track==Track.COMMUNITY?"community_json":"platform_json"),Board.class);
        // Only attach current profile links. Historical keys, names, ranks and scores stay unchanged.
        var index=board.entries().isEmpty()?Map.<String,ModelIdentityService.ModelIdentityView>of():models.canonicalIndex();
        var catalogIndex=new HashMap<String,String>();if(track==Track.PLATFORM&&!board.entries().isEmpty())for(var c:db.jdbc.queryForList("select id,model_identity_id from model_catalog where model_identity_id is not null"))catalogIndex.put(str(c,"id"),str(c,"model_identity_id"));
        var legacy=new HashMap<String,ModelIdentityService.ModelIdentityView>();
        var linked=new ArrayList<Row>();for(var entry:board.entries()){
            var identity=entry.identity;ModelIdentityService.ModelIdentityView model=null;
            if(identity.modelIdentityId!=null)model=index.get(identity.modelIdentityId);
            else if(track==Track.COMMUNITY){String key=identity.provider+"\n"+identity.model;if(!legacy.containsKey(key))legacy.put(key,models.existing(identity.model,identity.provider));model=legacy.get(key);}
            else model=index.get(catalogIndex.get(identity.key.split(":",2)[0]));
            if(model!=null)identity=new Identity(identity.key,identity.provider,identity.model,identity.harness,identity.harnessVersion,identity.attempts,identity.networkUsed,model.id(),model.status(),model.detailUrl(),identity.reasoningEffort);
            linked.add(new Row(identity,entry.rank,entry.score,entry.coverage,entry.status,entry.parts,entry.domains));
        }board=new Board(board.scope,board.id,board.track,board.policy,board.minimumSamples,board.sampleUnit,board.members,linked,board.valid,board.explanation);
        if(!meta.valid)board=new Board(board.scope,board.id,board.track,board.policy,board.minimumSamples,board.sampleUnit,board.members,List.of(),false,meta.reason);
        return new Global(meta,board);
    }
}
