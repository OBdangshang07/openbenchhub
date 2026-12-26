package io.openbenchhub.ranking;

import io.openbenchhub.auth.Actor;
import io.openbenchhub.benchmark.*;
import io.openbenchhub.common.*;
import io.openbenchhub.controlled.SuiteService;
import io.openbenchhub.model.ModelIdentityService;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.*;
import java.time.Instant;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import static io.openbenchhub.common.Db.*;
import static io.openbenchhub.ranking.RankingService.*;
import static io.openbenchhub.ranking.PreferenceRankingService.Source;

/** A new live policy. Published definitions, sealed evidence and historical snapshots remain immutable. */
@Service
@Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
public class LiveRankingService {
    public enum Scope { GLOBAL, SUITE }
    public enum Metric { PREFERENCE, RULE_SCORE }
    public static final String POLICY="AUTOMATIC_EVIDENCE_ADJUSTED_V2";
    private static final String SUITE_POLICY="AUTOMATIC_PARTIAL_COVERAGE_V1";
    private final Db db;private final Audit audit;private final RankingService ranks;
    private final PreferenceRankingService preferences;private final ModelIdentityService models;private final SuiteService suites;private final RankingReadCache cache;
    public LiveRankingService(Db db,Audit audit,RankingService ranks,PreferenceRankingService preferences,ModelIdentityService models,SuiteService suites,RankingReadCache cache){
        this.db=db;this.audit=audit;this.ranks=ranks;this.preferences=preferences;this.models=models;this.suites=suites;this.cache=cache;
    }
    public record LivePart(String versionId,@Schema(nullable=true) Double score,@Schema(nullable=true) Double rawScore,
        int samples,String sampleUnit,int comparisons,int artifacts,String status) {}
    public record ScoreAdjustment(boolean applied,int benchmarkFamilies,int participants,int startedAttempts,
        int independentSamples,String sampleUnit,@Schema(nullable=true) Double benchmarkDeduction,
        @Schema(nullable=true) Double sampleDeduction) {}
    public record LiveRow(String key,@Schema(nullable=true) String modelIdentityId,String model,String modelStatus,
        @Schema(nullable=true) String profileUrl,@Schema(nullable=true) Identity configuration,
        @Schema(nullable=true) Integer rank,@Schema(nullable=true) Double score,@Schema(nullable=true) Double observedScore,
        ScoreAdjustment scoreAdjustment,String status,
        int coveredBenchmarks,int totalBenchmarks,int coveredDomains,int totalDomains,int participants,int startedAttempts,int comparisons,
        List<LivePart> parts,List<Domain> domains) {}
    public record LiveBoard(Scope scope,@Schema(nullable=true) String scopeId,Track track,Metric metric,Source source,
        String policy,Instant asOf,int minimumSamples,String sampleUnit,int availableBenchmarks,int qualifiedBenchmarks,int excludedBenchmarks,
        List<Member> members,List<LiveRow> entries,String explanation) {}
    public record PoolState(String benchmarkId,@Schema(nullable=true) String versionId,String slug,String title,String category,
        @Schema(nullable=true) String number,String state,int qualifiedModels,int artifacts,int participants,int startedAttempts,int comparisons,
        boolean excluded,@Schema(nullable=true) String moderationReason,@Schema(nullable=true) Instant updatedAt) {}
    public record ExclusionInput(@NotNull Boolean excluded,@NotBlank @Size(max=2000) String reason) {}
    private record Item(String key,String id,String name,String status,String url,Identity configuration,LivePart part) {}
    private record Task(String family,Member member,List<Item> items,Map<String,Set<String>> samples,int participants,int startedAttempts,
            int comparisons,int artifacts,boolean unsupported,boolean disconnected,String inactiveStatus) {
        int qualified(){return (int)items.stream().filter(i->i.part.status().equals("RANKED")).count();}
    }
    private record Selection(List<Task> tasks,List<PoolState> pool,int available,int excluded) {}
    private record Moderation(boolean excluded,String reason,Instant updatedAt) {}
    private static final class ModelRow {
        final Item identity;final Map<String,LivePart> parts=new HashMap<>();final Set<String> participants=new HashSet<>();
        ModelRow(Item item){identity=item;}
    }
    private void validate(Metric metric,Source source){if(metric==Metric.RULE_SCORE && source!=Source.ALL)throw ApiException.bad("Comparison source filters apply only to artifact preferences");}
    private Map<String,Moderation> moderation(){var values=new HashMap<String,Moderation>();for(var row:db.jdbc.queryForList("select benchmark_id,excluded,reason,updated_at from ranking_moderation"))values.put(str(row,"benchmark_id"),new Moderation(Boolean.TRUE.equals(row.get("excluded")),str(row,"reason"),instant(row,"updated_at")));return values;}
    private String family(String version){return str(db.one("select benchmark_id from benchmark_versions where id=?",version),"benchmark_id");}

    private Task task(String family,String version,int weight,Track track,Metric metric,Source source,int minimum,
            Map<String,ModelIdentityService.ModelIdentityView> modelIndex) {
        var member=ranks.descriptor(version,weight);var items=new ArrayList<Item>();
        int participants=0,startedAttempts=0,comparisons=0,artifacts=0;boolean unsupported=false,disconnected=false;
        Map<String,Set<String>> samples;
        if(metric==Metric.PREFERENCE){
            var result=preferences.liveVersion(version,track,source,modelIndex);var board=result.board();samples=result.samples();unsupported=!board.supported();disconnected=board.groups()>1;
            participants=board.participants();comparisons=board.comparisons();
            var population=board.entries().stream().filter(e->e.score()!=null).toList();
            for(var e:board.entries()){
                Double normalized=null;
                if(e.score()!=null && !disconnected && population.size()>=2){
                    int below=0,ties=0;
                    for(var other:population){if(other.score()<e.score()-1e-6)below++;else if(Math.abs(other.score()-e.score())<=1e-6)ties++;}
                    normalized=100.0*(below+0.5*(ties-1))/(population.size()-1);
                }
                String status=e.score()==null?"AWAITING_SCORE":disconnected?"DISCONNECTED":e.participants()<minimum?"INSUFFICIENT_SAMPLES":"RANKED";
                if(normalized==null && status.equals("RANKED"))status="AWAITING_SCORE";
                var part=new LivePart(version,normalized,e.score(),e.participants(),"VOTER_ACCOUNTS",e.comparisons(),e.artifacts(),status);
                items.add(new Item(e.key(),e.modelIdentityId(),e.model(),e.modelStatus(),e.profileUrl(),null,part));artifacts+=e.artifacts();
            }
        }else{
            var result=ranks.liveVersion(version,track,minimum);var board=result.board();samples=result.samples();
            disconnected=board.entries().stream().anyMatch(row->row.parts().getFirst().status().equals("DISCONNECTED"));
            var sampleIds=new HashSet<String>();samples.values().forEach(sampleIds::addAll);
            participants=(int)sampleIds.stream().filter(s->s.startsWith("account:")).count();
            startedAttempts=(int)sampleIds.stream().filter(s->s.startsWith("attempt:")).count();
            comparisons=result.comparisons().values().stream().mapToInt(Integer::intValue).sum()/2;
            for(var row:board.entries()){
                var p=row.parts().getFirst();var identity=row.identity();
                String status=p.status().equals("RANKED") && p.samples()<minimum?"INSUFFICIENT_SAMPLES":p.status();
                items.add(new Item(identity.key(),identity.modelIdentityId(),identity.model(),identity.modelStatus(),identity.profileUrl(),identity,
                    new LivePart(version,p.score(),p.score(),p.samples(),unit(member,track,metric),result.comparisons().getOrDefault(identity.key(),0),p.artifacts(),status)));artifacts+=p.artifacts();
            }
        }
        return new Task(family,member,items,samples,participants,startedAttempts,comparisons,artifacts,unsupported,disconnected,null);
    }
    private String unit(Member member,Track track,Metric metric){return metric==Metric.PREFERENCE||member.method().equals("BRADLEY_TERRY_V1")?"VOTER_ACCOUNTS":track==Track.COMMUNITY?"CONTRIBUTOR_ACCOUNTS":"STARTED_ATTEMPTS";}
    private Task inactive(String family,Member member,String status){return new Task(family,member,List.of(),Map.of(),0,0,0,0,false,false,status);}

    private Selection selectGlobal(Track track,Metric metric,Source source,int minimum) {
        var moderated=moderation();var index=models.canonicalIndex();var families=new LinkedHashMap<String,List<Map<String,Object>>>();
        for(var row:db.jdbc.queryForList("select v.id,v.benchmark_id,v.title,v.category,v.kind,v.number,b.slug from benchmark_versions v join benchmarks b on b.id=v.benchmark_id where v.status='PUBLISHED' and b.active=true order by b.id,v.published_at desc,v.created_at desc,v.id desc"))
            families.computeIfAbsent(str(row,"benchmark_id"),key->new ArrayList<>()).add(row);
        var tasks=new ArrayList<Task>();var pool=new ArrayList<PoolState>();int excluded=0;
        for(var entry:families.entrySet()){
            String family=entry.getKey();var newest=entry.getValue().getFirst();var rule=moderated.get(family);
            boolean blocked=rule!=null&&rule.excluded();
            if(blocked){excluded++;pool.add(new PoolState(family,str(newest,"id"),str(newest,"slug"),str(newest,"title"),str(newest,"category"),str(newest,"number"),"EXCLUDED",0,0,0,0,0,true,rule.reason(),rule.updatedAt()));continue;}
            Task chosen=null;
            for(var version:entry.getValue()){
                if("EXTERNAL_INDEX".equals(str(version,"kind")))continue;
                var candidate=task(family,str(version,"id"),1,track,metric,source,minimum,index);
                if(chosen==null)chosen=candidate;
                if(!candidate.unsupported() && candidate.qualified()>0){chosen=candidate;break;}
            }
            String state=chosen==null||chosen.unsupported()?"UNSUPPORTED":chosen.qualified()>0?"QUALIFIED":chosen.disconnected()?"DISCONNECTED":"WAITING_SAMPLES";
            if(chosen!=null && !chosen.unsupported())tasks.add(chosen);
            pool.add(new PoolState(family,chosen==null?str(newest,"id"):chosen.member().versionId(),str(newest,"slug"),chosen==null?str(newest,"title"):chosen.member().title(),chosen==null?str(newest,"category"):chosen.member().category(),chosen==null?str(newest,"number"):chosen.member().number(),state,
                chosen==null?0:chosen.qualified(),chosen==null?0:chosen.artifacts(),chosen==null?0:chosen.participants(),chosen==null?0:chosen.startedAttempts(),chosen==null?0:chosen.comparisons(),false,rule==null?null:rule.reason(),rule==null?null:rule.updatedAt()));
        }
        return new Selection(tasks,pool,families.size(),excluded);
    }

    public LiveBoard board(Scope scope,String scopeId,Track track,Metric metric,Source source){
        return cache.get("live-board",LiveBoard.class,()->computeBoard(scope,scopeId,track,metric,source),scope,scopeId,track,metric,source);
    }
    private LiveBoard computeBoard(Scope scope,String scopeId,Track track,Metric metric,Source source){
        validate(metric,source);int minimum=3;Selection selection;
        if(scope==Scope.GLOBAL){if(scopeId!=null&&!scopeId.isBlank())throw ApiException.bad("GLOBAL has no scopeId");selection=selectGlobal(track,metric,source,minimum);}
        else {
            if(scopeId==null||scopeId.isBlank())throw ApiException.bad("A published suite ID is required");
            var suite=suites.rankingSuite(scopeId);minimum=suite.definition().minimumRuns();var moderated=moderation();var index=models.canonicalIndex();var tasks=new ArrayList<Task>();int excluded=0;
            for(var m:suite.definition().members()){
                String family=family(m.versionId());var rule=moderated.get(family);
                boolean available=db.jdbc.queryForObject("select count(*) from benchmark_versions v join benchmarks b on b.id=v.benchmark_id where v.id=? and v.status='PUBLISHED' and b.active=true",Integer.class,m.versionId())>0;
                if(rule!=null&&rule.excluded())excluded++;
                if(!available){tasks.add(inactive(family,new Member(m.versionId(),"","","不可用基准","UNAVAILABLE",m.weight(),"","UNAVAILABLE"),"UNAVAILABLE"));continue;}
                if(rule!=null&&rule.excluded()){tasks.add(inactive(family,ranks.descriptor(m.versionId(),m.weight()),"EXCLUDED"));continue;}
                tasks.add(task(family,m.versionId(),m.weight(),track,metric,source,minimum,index));
            }
            selection=new Selection(tasks,List.of(),tasks.size(),excluded);
        }
        return aggregate(scope,scopeId,track,metric,source,minimum,selection);
    }

    private LiveBoard aggregate(Scope scope,String scopeId,Track track,Metric metric,Source source,int minimum,Selection selection){
        var adopted=scope==Scope.GLOBAL?selection.tasks().stream().filter(t->t.qualified()>0).toList():selection.tasks();
        var groups=new TreeMap<String,ModelRow>();
        for(var task:adopted)for(var item:task.items()){
            var row=groups.computeIfAbsent(item.key(),key->new ModelRow(item));row.parts.put(task.member().versionId(),item.part());
            row.participants.addAll(task.samples().getOrDefault(item.key(),Set.of()));
        }
        var entries=new ArrayList<LiveRow>();int totalDomains=BenchmarkSpec.Category.values().length;
        for(var group:groups.values()){
            var parts=new ArrayList<LivePart>();var domains=new ArrayList<Domain>();int covered=0;double weighted=0,weight=0;
            var qualifiedFamilies=new HashSet<String>();var qualifiedSamples=new HashSet<String>();
            for(var task:adopted){var part=group.parts.getOrDefault(task.member().versionId(),new LivePart(task.member().versionId(),null,null,0,unit(task.member(),track,metric),0,0,task.inactiveStatus()==null?"MISSING":task.inactiveStatus()));parts.add(part);
                if(part.status().equals("RANKED")){covered++;weighted+=part.score()*task.member().weight();weight+=task.member().weight();
                    qualifiedFamilies.add(task.family());qualifiedSamples.addAll(task.samples().getOrDefault(group.identity.key(),Set.of()));}}
            for(var category:BenchmarkSpec.Category.values()){
                var selected=adopted.stream().filter(t->t.member().category().equals(category.name())).toList();
                var scores=selected.stream().map(t->group.parts.get(t.member().versionId())).filter(Objects::nonNull).filter(p->p.status().equals("RANKED")).mapToDouble(LivePart::score).toArray();
                domains.add(new Domain(category.name(),scores.length==0?null:Arrays.stream(scores).average().orElseThrow(),scores.length,selected.size()));
            }
            int coveredDomains=(int)domains.stream().filter(d->d.score()!=null).count();
            Double observed=covered==0?null:scope==Scope.SUITE?weighted/weight:domains.stream().filter(d->d.score()!=null).mapToDouble(Domain::score).average().orElseThrow();
            var i=group.identity;
            int accounts=(int)group.participants.stream().filter(s->s.startsWith("account:")).count();
            int attempts=(int)group.participants.stream().filter(s->s.startsWith("attempt:")).count();
            int rankedAccounts=(int)qualifiedSamples.stream().filter(s->s.startsWith("account:")).count();
            int rankedAttempts=(int)qualifiedSamples.stream().filter(s->s.startsWith("attempt:")).count();
            int independentSamples=rankedAccounts+rankedAttempts;
            String evidenceUnit=rankedAttempts==0?(metric==Metric.PREFERENCE?"VOTER_ACCOUNTS":"INDEPENDENT_ACCOUNTS"):
                rankedAccounts==0?"STARTED_ATTEMPTS":"ACCOUNTS_AND_STARTED_ATTEMPTS";
            boolean adjusted=scope==Scope.GLOBAL&&observed!=null;
            var calculation=adjusted?EvidenceScore.calculate(observed,qualifiedFamilies.size(),independentSamples):null;
            Double score=calculation==null?observed:Double.valueOf(calculation.score());
            var adjustment=new ScoreAdjustment(adjusted,qualifiedFamilies.size(),rankedAccounts,rankedAttempts,independentSamples,evidenceUnit,
                calculation==null?null:calculation.benchmarkDeduction(),calculation==null?null:calculation.sampleDeduction());
            entries.add(new LiveRow(i.key(),i.id(),i.name(),i.status(),i.url(),i.configuration(),null,score,observed,adjustment,score==null?"CANDIDATE":"RANKED",covered,adopted.size(),coveredDomains,totalDomains,accounts,attempts,parts.stream().mapToInt(LivePart::comparisons).sum(),parts,domains));
        }
        entries.sort(Comparator.comparing(LiveRow::score,Comparator.nullsLast(Comparator.reverseOrder())).thenComparing(LiveRow::model).thenComparing(LiveRow::key));
        var ranked=new ArrayList<LiveRow>();int rank=0;Double last=null;
        for(int i=0;i<entries.size();i++){var r=entries.get(i);if(r.score()!=null&&(last==null||Math.abs(last-r.score())>1e-6)){rank=i+1;last=r.score();}
            ranked.add(new LiveRow(r.key(),r.modelIdentityId(),r.model(),r.modelStatus(),r.profileUrl(),r.configuration(),r.score()==null?null:rank,r.score(),r.observedScore(),r.scoreAdjustment(),r.status(),r.coveredBenchmarks(),r.totalBenchmarks(),r.coveredDomains(),r.totalDomains(),r.participants(),r.startedAttempts(),r.comparisons(),r.parts(),r.domains()));}
        return new LiveBoard(scope,scopeId,track,metric,source,scope==Scope.GLOBAL?POLICY:SUITE_POLICY,Instant.now(),minimum,metric==Metric.PREFERENCE?"VOTER_ACCOUNTS":track==Track.COMMUNITY?"CONTRIBUTOR_OR_VOTER_ACCOUNTS":"STARTED_ATTEMPTS_OR_VOTER_ACCOUNTS",selection.available(),(int)selection.tasks().stream().filter(t->t.qualified()>0).count(),selection.excluded(),adopted.stream().map(Task::member).toList(),ranked,
            "自动榜随当前公开投票、评分和管理排除重新计算，无需发布批次。每个模型至少一项达到样本门槛即可排名，缺项不记零。全站先平均每个已评分领域内的达标基准，再将已评分领域等权平均；基准集只按已达标成员的原权重归一化。"
            +(scope==Scope.GLOBAL?"已测表现保留上述平均值；总榜分=max(0,min(100,已测表现−15/√达标基准数−15/√独立证据数))，按总榜分排名。达标基准按家族去重；独立证据只统计达标分项，账户与已开始尝试分别跨题去重。作品偏好的独立证据是参评账户；规则计分保留贡献/投票账户与受控尝试的单位，尝试不称为人数。证据调整是公开排序规则，不是统计置信区间；更多测试不能替代优秀成绩。单基准、基准集成绩不作此调整。":"")
            +(metric==Metric.PREFERENCE?"作品偏好按模型归名，保留未确认声明，不要求完整运行信息；每项按参评账户去重，同一人的重复模型组合仍先平均。基准内已评价模型名次转为0–100位置指数，平分采用中位位置，再计算部分覆盖综合指数；它不是原始胜率、正确率或跨题BT强度。比较图多组时不合成跨组分，仍可查看单基准组内结果。":"按规则成绩保留题目评分方式、合规运行条件与模型确认要求；社区按贡献者去重，平台按已开始尝试。")
            +"只测少数基准的高分不表示全面优于覆盖更广的模型；覆盖范围不同，综合分的可比性有限。未评分保持未知，参评人数跨题去重，票数与独立样本分开展示。历史固定批次保持原分数。");
    }

    public LiveBoard model(String id,Track track,Metric metric,Source source){models.readable(id,null);var model=models.canonical(id);models.readable(model.id(),null);var board=board(Scope.GLOBAL,null,track,metric,source);return new LiveBoard(board.scope(),board.scopeId(),board.track(),board.metric(),board.source(),board.policy(),board.asOf(),board.minimumSamples(),board.sampleUnit(),board.availableBenchmarks(),board.qualifiedBenchmarks(),board.excludedBenchmarks(),board.members(),board.entries().stream().filter(r->model.id().equals(r.modelIdentityId())).toList(),board.explanation());}
    public List<PoolState> pool(Actor actor,Track track,Metric metric,Source source){actor.requireAdmin();validate(metric,source);return selectGlobal(track,metric,source,3).pool();}
    @Transactional public void exclude(Actor actor,String benchmarkId,ExclusionInput input){actor.requireAdmin();db.one("select id from benchmarks where id=? for update",benchmarkId);String reason=input.reason().strip();
        int updated=db.jdbc.update("update ranking_moderation set excluded=?,reason=?,updated_by=?,updated_at=? where benchmark_id=?",input.excluded(),reason,actor.id(),now(),benchmarkId);
        if(updated==0)db.jdbc.update("insert into ranking_moderation values (?,?,?,?,?)",benchmarkId,input.excluded(),reason,actor.id(),now());
        audit.record(actor.id(),input.excluded()?"LIVE_RANKING_EXCLUDED":"LIVE_RANKING_RESTORED",benchmarkId,reason);
    }
}
