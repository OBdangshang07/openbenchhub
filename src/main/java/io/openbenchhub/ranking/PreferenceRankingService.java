package io.openbenchhub.ranking;

import io.openbenchhub.benchmark.*;
import io.openbenchhub.common.*;
import io.openbenchhub.model.ModelIdentityService;
import io.openbenchhub.submission.RunConfig;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import static io.openbenchhub.common.Db.str;

/** Live artifact preferences, deliberately separate from comparable execution scores and snapshots. */
@Service
@Transactional(readOnly=true, isolation=Isolation.REPEATABLE_READ)
public class PreferenceRankingService {
    public enum Source { ALL, ANONYMOUS, COMMUNITY }
    public static final String POLICY = "LIVE_ARTIFACT_PREFERENCE_V2";
    private final Db db;
    private final Json json;
    private final BenchmarkService benchmarks;
    private final ModelIdentityService models;private final RankingReadCache cache;

    public PreferenceRankingService(Db db, Json json, BenchmarkService benchmarks, ModelIdentityService models,RankingReadCache cache) {
        this.db=db; this.json=json; this.benchmarks=benchmarks; this.models=models;this.cache=cache;
    }

    public record PreferenceRow(String key, @Schema(nullable=true) String modelIdentityId, String model,
        String modelStatus, @Schema(nullable=true) String profileUrl, @Schema(nullable=true) Double score,
        @Schema(nullable=true) Integer rank, @Schema(nullable=true) Integer group,
        @Schema(nullable=true) Integer groupRank, int participants, int comparisons,
        int anonymousParticipants, int communityParticipants, int artifacts, String status,
        int wins, int ties, int losses, @Schema(nullable=true) Double winRate,
        int opponents, int effectiveComparisons) {}
    public record PreferenceBoard(String versionId, RankingService.Track track, Source source, String policy,
        boolean supported, int participants, int comparisons, int abstentions,
        int anonymousParticipants, int communityParticipants, int anonymousComparisons,
        int communityComparisons, int comparableComparisons, int evaluatedModels, int totalModels,
        int groups, List<PreferenceRow> entries, String explanation) {}
    record LiveVersion(PreferenceBoard board,Map<String,Set<String>> samples) {}

    private static final class Counts {
        final Set<String> voters=new HashSet<>(), anonymous=new HashSet<>(), community=new HashSet<>();
        int comparisons, anonymousComparisons, comparable;
        void add(String voter, boolean anon, boolean eligible) {
            voters.add(voter); (anon?anonymous:community).add(voter); comparisons++;
            if(anon) anonymousComparisons++;
            if(eligible) comparable++;
        }
    }
    private static final class ModelStats {
        final String key, id, name, status, url;
        final Counts counts=new Counts();
        final Set<String> opponents=new HashSet<>();
        int artifacts,wins,ties,losses,effectiveComparisons;
        Double score;
        Integer group, groupRank;
        ModelStats(String key, String id, String name, String status, String url) {
            this.key=key; this.id=id; this.name=name; this.status=status; this.url=url;
        }
    }
    private record VoterPair(String left, String right, String voter) {}
    private static final class Average {
        double total; int count;
        void add(double value) { total+=value; count++; }
        double value() { return total/count; }
    }

    public PreferenceBoard version(String versionId, RankingService.Track track, Source source) {
        return cache.get("preference-version",PreferenceBoard.class,()->version(versionId,track,source,models.canonicalIndex()),versionId,track,source);
    }
    PreferenceBoard version(String versionId, RankingService.Track track, Source source,
            Map<String,ModelIdentityService.ModelIdentityView> modelIndex) {
        return liveVersion(versionId,track,source,modelIndex).board();
    }
    LiveVersion liveVersion(String versionId, RankingService.Track track, Source source,
            Map<String,ModelIdentityService.ModelIdentityView> modelIndex) {
        var spec=benchmarks.spec(benchmarks.published(versionId));
        boolean supported=spec.kind()!=BenchmarkSpec.Kind.EXTERNAL_INDEX && spec.output().kind()!=BenchmarkSpec.OutputKind.FILES;
        var groups=new TreeMap<String,ModelStats>();
        var artifacts=new HashMap<String,ModelStats>();
        if(supported) {
            var index=modelIndex;
            String provenance=track==RankingService.Track.COMMUNITY?"SELF_REPORTED":"PLATFORM_CONTROLLED";
            for(var row:db.jdbc.queryForList("select s.id,s.run_config_json,a.model_identity_id from effective_submissions s left join submission_model_assignments a on a.submission_id=s.id where s.version_id=? and s.status='SEALED' and s.provenance=? and s.model_rank_eligible=true order by s.created_at,s.id",versionId,provenance)) {
                var run=json.read(str(row,"run_config_json"),RunConfig.class);
                var model=index.get(str(row,"model_identity_id"));
                // Unassigned legacy declarations stay explicitly unconfirmed; never write inferred assignments here.
                String key=model==null?"unassigned:"+Json.hash(ModelIdentityService.namespace(run.provider())+"\n"+ModelIdentityService.key(run.model())):model.id();
                var identity=model;
                var stats=groups.computeIfAbsent(key,k->new ModelStats(k,identity==null?null:identity.id(),
                    identity==null?run.model():identity.displayName(),identity==null?"PENDING":identity.status(),identity==null?null:identity.detailUrl()));
                stats.artifacts++; artifacts.put(str(row,"id"),stats);
            }
        }
        var total=new Counts(); int abstentions=0;
        var outcomes=new HashMap<VoterPair,Average>();
        if(!artifacts.isEmpty()) {
            // No round-status filter: each sealed vote counts immediately, including incomplete/unrevealed rounds.
            for(var vote:db.jdbc.queryForList("select p.left_id,p.right_id,p.user_id,p.choice,p.ranking_eligible,r.mode from blind_pairs p join user_accounts voter on voter.id=p.user_id and voter.disabled=false and voter.votes_excluded=false left join comparison_rounds r on r.id=p.round_id where p.version_id=? and p.choice is not null",versionId)) {
                var left=artifacts.get(str(vote,"left_id")); var right=artifacts.get(str(vote,"right_id"));
                if(left==null || right==null || left==right) continue;
                // Old votes without recorded mode cannot prove anonymous exposure rules were followed.
                boolean anonymous="ANONYMOUS".equals(str(vote,"mode"));
                if(source==Source.ANONYMOUS && !anonymous || source==Source.COMMUNITY && anonymous) continue;
                String choice=str(vote,"choice");
                if("ABSTAIN".equals(choice)) { abstentions++; continue; }
                if(!Set.of("LEFT","RIGHT","TIE").contains(choice)) continue;
                String voter=str(vote,"user_id"); boolean eligible=Boolean.TRUE.equals(vote.get("ranking_eligible"));
                total.add(voter,anonymous,eligible); left.counts.add(voter,anonymous,eligible); right.counts.add(voter,anonymous,eligible);
                left.opponents.add(right.key); right.opponents.add(left.key);
                if("TIE".equals(choice)) {left.ties++; right.ties++;}
                else if("LEFT".equals(choice)) {left.wins++; right.losses++;}
                else {left.losses++; right.wins++;}
                boolean forward=left.key.compareTo(right.key)<0;
                double score="TIE".equals(choice)?0.5:"LEFT".equals(choice)?1:0;
                outcomes.computeIfAbsent(new VoterPair(forward?left.key:right.key,forward?right.key:left.key,voter),k->new Average()).add(forward?score:1-score);
            }
        }
        int components=fitComponents(groups,outcomes);
        var ordered=new ArrayList<>(groups.values());
        ordered.sort(Comparator.comparing((ModelStats m)->m.group,Comparator.nullsLast(Comparator.naturalOrder()))
            .thenComparing(m->m.groupRank,Comparator.nullsLast(Comparator.naturalOrder())).thenComparing(m->m.name).thenComparing(m->m.key));
        var entries=ordered.stream().map(m->new PreferenceRow(m.key,m.id,m.name,m.status,m.url,m.score,
            components==1?m.groupRank:null,m.group,m.groupRank,m.counts.voters.size(),m.counts.comparisons,
            m.counts.anonymous.size(),m.counts.community.size(),m.artifacts,
            m.score==null?"AWAITING_VOTES":m.counts.voters.size()<3?"SMALL_SAMPLE":"PROVISIONAL",
            m.wins,m.ties,m.losses,m.counts.comparisons==0?null:100.0*(m.wins+0.5*m.ties)/m.counts.comparisons,
            m.opponents.size(),m.effectiveComparisons)).toList();
        var board=new PreferenceBoard(versionId,track,source,POLICY,supported,total.voters.size(),total.comparisons,abstentions,
            total.anonymous.size(),total.community.size(),total.anonymousComparisons,total.comparisons-total.anonymousComparisons,
            total.comparable,(int)entries.stream().filter(r->r.score()!=null).count(),entries.size(),components,entries,
            "每票提交即保存，中途退出仍有效，无需评完所有作品。参评人数按账户去重，弃权和同模型对比不计分。胜平负与原始胜率按实际场次展示，平局计半胜；计分则将每人对同一模型组合的多次投票先平均，再等权计入。估计分综合胜负和对手表现，并对每个模型使用固定保守约束（Bradley–Terry，log-strength L2 精度 1），证据较少时靠近 50；不按每个对手添加虚拟票，不直接按胜场或胜率排序。分数不是正确率，只比较当前连通组的已上传作品，不能跨组、筛选或基准比较；不同组没有总名次。少量参评者或对手时排名容易变化，微小分差不代表确定的能力差距，3 人参评也不意味着统计显著。未评价不是零分。全部对比可能含已知来源、作者参评及运行条件未声明的作品；历史未记录模式的票保守归入社区对比。模型名称来自上传声明，归名不等于调用验证。这里是暂定作品偏好，不替代按基准规则计分的成绩；达标后按基准内位置指数进入自动作品偏好总榜及基准集榜，原始估计分不直接跨基准平均。");
        var samples=new HashMap<String,Set<String>>();
        for(var m:groups.values()){var accounts=new HashSet<String>();for(String voter:m.counts.voters)accounts.add("account:"+voter);samples.put(m.key,accounts);}
        return new LiveVersion(board,samples);
    }

    /** Sparse graph and independent fits prevent an unrelated component from changing another group's scores. */
    private int fitComponents(Map<String,ModelStats> models, Map<VoterPair,Average> outcomes) {
        var wins=new TreeMap<String,Map<String,Double>>();
        for(var item:outcomes.entrySet()) {
            var pair=item.getKey(); double value=item.getValue().value();
            wins.computeIfAbsent(pair.left,k->new TreeMap<>()).merge(pair.right,value,Double::sum);
            wins.computeIfAbsent(pair.right,k->new TreeMap<>()).merge(pair.left,1-value,Double::sum);
            models.get(pair.left).effectiveComparisons++; models.get(pair.right).effectiveComparisons++;
        }
        var visited=new HashSet<String>(); int component=0;
        for(String root:wins.keySet()) {
            if(visited.contains(root)) continue;
            var keys=new TreeSet<String>(); var queue=new ArrayDeque<String>(); queue.add(root);
            while(!queue.isEmpty()) {
                String key=queue.remove(); if(!visited.add(key)) continue;
                keys.add(key); for(String other:wins.get(key).keySet()) if(!visited.contains(other)) queue.add(other);
            }
            component++;
            var componentWins=new TreeMap<String,Map<String,Double>>();
            for(String key:keys) componentWins.put(key,wins.get(key));
            var scores=RegularizedBradleyTerry.scores(componentWins);
            var ranked=new ArrayList<ModelStats>();
            for(String key:keys) {
                var m=models.get(key); m.score=scores.get(key); m.group=component; ranked.add(m);
            }
            ranked.sort(Comparator.comparing((ModelStats m)->m.score).reversed().thenComparing(m->m.key));
            int rank=0; Double previous=null;
            for(int i=0;i<ranked.size();i++) {
                // Solver tolerance can leave a few billionths between mathematically tied strengths.
                var m=ranked.get(i); if(previous==null || Math.abs(m.score-previous)>1e-6) {rank=i+1; previous=m.score;}
                m.groupRank=rank;
            }
        }
        return component;
    }
}
