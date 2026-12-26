package io.openbenchhub.ranking;

import io.openbenchhub.benchmark.*;
import io.openbenchhub.common.*;
import io.openbenchhub.model.ModelIdentityService;
import io.openbenchhub.submission.RunConfig;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import static io.openbenchhub.common.Db.str;

/** Live, public eligibility counts for the chosen immutable batch. Never substitutes preference votes for scores. */
@Service
@Transactional(readOnly=true, isolation=Isolation.REPEATABLE_READ)
public class RankingDiagnosticsService {
    private final RankingService rankings;
    private final BenchmarkService benchmarks;
    private final ModelIdentityService models;
    private final Db db;
    private final Json json;
    public RankingDiagnosticsService(RankingService rankings,BenchmarkService benchmarks,ModelIdentityService models,Db db,Json json) {
        this.rankings=rankings;this.benchmarks=benchmarks;this.models=models;this.db=db;this.json=json;
    }
    public record MemberDiagnostic(RankingService.Member member,int artifacts,int completeDeclarations,
        int incompleteDeclarations,int outsideRules,int unconfirmedArtifacts,int comparableArtifacts,
        int scoredArtifacts,int preferenceVotes,int preferenceParticipants,int eligibleVotes,int eligibleParticipants,
        List<String> issues) {}
    public record Diagnostics(@Schema(nullable=true) String snapshotId,Instant asOf,RankingService.Track track,
        int minimumSamples,int publishedRankedModels,int publishedCandidates,List<String> missingDomains,
        int artifacts,int preferenceVotes,int preferenceParticipants,List<MemberDiagnostic> members,String explanation) {}
    private record Artifact(RankingService.Identity identity,String preferenceKey,boolean comparable,boolean modelEligible) {}

    public Diagnostics global(RankingService.Track track,String snapshotId) {
        var published=rankings.global(track,snapshotId);
        var selected=published.board().members();
        var index=models.canonicalIndex();
        var diagnostics=new ArrayList<MemberDiagnostic>();
        var domains=new HashSet<String>();
        var allVoters=new HashSet<String>();
        String provenance=track==RankingService.Track.COMMUNITY?"SELF_REPORTED":"PLATFORM_CONTROLLED";
        for(var member:selected) {
            // Withdrawn tasks and hidden artifacts never become visible through diagnostics.
            if(db.jdbc.queryForObject("select count(*) from benchmark_versions v join benchmarks b on b.id=v.benchmark_id where v.id=? and v.status='PUBLISHED' and b.active=true",Integer.class,member.versionId())==0)continue;
            domains.add(member.category());
            var spec=benchmarks.spec(benchmarks.published(member.versionId()));
            var artifacts=new HashMap<String,Artifact>();
            int complete=0,outside=0,unconfirmed=0,comparable=0;
            String sql=track==RankingService.Track.COMMUNITY
                ? "select s.id,s.run_config_json,s.model_rank_eligible,a.model_identity_id from effective_submissions s left join submission_model_assignments a on a.submission_id=s.id where s.version_id=? and s.status='SEALED' and s.provenance=?"
                : "select distinct s.id,s.run_config_json,s.leaderboard_eligibility,m.model_identity_id,r.model_id,r.harness_id,m.provider,m.display_name,m.revision model_revision,h.name harness_name,h.revision harness_revision from effective_submissions s join controlled_run_items i on i.submission_id=s.id join controlled_runs r on r.id=i.run_id join model_catalog m on m.id=r.model_id join harness_catalog h on h.id=r.harness_id where s.version_id=? and s.status='SEALED' and s.provenance=? and i.started_at is not null";
            for(var row:db.jdbc.queryForList(sql,member.versionId(),provenance)) {
                var run=json.read(str(row,"run_config_json"),RunConfig.class);
                var model=index.get(str(row,"model_identity_id"));
                if(run.declarationsComplete())complete++;
                if(run.outsideRules(spec))outside++;
                boolean modelEligible=track!=RankingService.Track.COMMUNITY || (Boolean.TRUE.equals(row.get("model_rank_eligible")) || row.get("model_rank_eligible") instanceof Number n && n.intValue()!=0);
                boolean confirmed=modelEligible && model!=null && "CONFIRMED".equals(model.status());
                if(!confirmed)unconfirmed++;
                boolean accepted=run.comparable(spec) && confirmed && (track==RankingService.Track.COMMUNITY || "SUITE_CANDIDATE".equals(str(row,"leaderboard_eligibility")));
                if(accepted)comparable++;
                String preferenceKey=model==null?"unassigned:"+Json.hash(ModelIdentityService.namespace(run.provider())+"\n"+ModelIdentityService.key(run.model())):model.id();
                artifacts.put(str(row,"id"),new Artifact(track==RankingService.Track.COMMUNITY?rankings.identity(run,model):rankings.platform(row,model),preferenceKey,accepted,modelEligible));
            }
            var scored=new HashSet<String>();
            for(var row:db.jdbc.queryForList("select e.submission_id from evaluations e where e.version_id=? and e.method=? and e.score is not null and e.status<>'UNVERIFIABLE' and (?<>'IMAGE_ANSWERS_V1' or e.status='COMPLETED') and not exists(select 1 from evaluations n where n.supersedes_id=e.id)",member.versionId(),member.method(),member.method())) {
                var artifact=artifacts.get(str(row,"submission_id"));
                if(artifact!=null && artifact.comparable())scored.add(str(row,"submission_id"));
            }
            int votes=0,eligible=0;var voters=new HashSet<String>();var eligibleVoters=new HashSet<String>();
            for(var row:db.jdbc.queryForList("select p.left_id,p.right_id,p.user_id,p.ranking_eligible from blind_pairs p join user_accounts voter on voter.id=p.user_id and voter.disabled=false and voter.votes_excluded=false where p.version_id=? and p.choice in ('LEFT','RIGHT','TIE')",member.versionId())) {
                var left=artifacts.get(str(row,"left_id"));var right=artifacts.get(str(row,"right_id"));
                if(left==null || right==null || !left.modelEligible() || !right.modelEligible() || left.preferenceKey().equals(right.preferenceKey()))continue;
                String voter=str(row,"user_id");votes++;voters.add(voter);allVoters.add(voter);
                if("BRADLEY_TERRY_V1".equals(member.method())
                    && Boolean.TRUE.equals(row.get("ranking_eligible")) && left.comparable() && right.comparable()
                    && !left.identity().key().equals(right.identity().key())) {eligible++;eligibleVoters.add(voter);}
            }
            var issues=new ArrayList<String>();
            if(artifacts.isEmpty())issues.add("NO_ARTIFACTS");
            if(complete<artifacts.size())issues.add("INCOMPLETE_DECLARATIONS");
            if(outside>0)issues.add("OUTSIDE_RULES");
            if(unconfirmed>0)issues.add("UNCONFIRMED_MODELS");
            if(!"BRADLEY_TERRY_V1".equals(member.method()) && scored.isEmpty())issues.add("MISSING_RULE_SCORES");
            if("BRADLEY_TERRY_V1".equals(member.method()) && eligible==0)issues.add("NO_ELIGIBLE_PAIRWISE_VOTES");
            if(track==RankingService.Track.PLATFORM)issues.add("PLATFORM_ATTEMPTS_REQUIRE_BATCH_ACCOUNTING");
            diagnostics.add(new MemberDiagnostic(member,artifacts.size(),complete,artifacts.size()-complete,outside,
                unconfirmed,comparable,scored.size(),votes,voters.size(),eligible,eligibleVoters.size(),issues));
        }
        var missing=Arrays.stream(BenchmarkSpec.Category.values()).filter(c->c!=BenchmarkSpec.Category.MULTIMODAL)
            .map(Enum::name).filter(c->!domains.contains(c)).toList();
        return new Diagnostics(published.snapshot()==null?null:published.snapshot().id(),Instant.now(),track,
            published.board().minimumSamples(),(int)published.board().entries().stream().filter(r->r.rank()!=null).count(),
            (int)published.board().entries().stream().filter(r->r.rank()==null).count(),missing,
            diagnostics.stream().mapToInt(MemberDiagnostic::artifacts).sum(),diagnostics.stream().mapToInt(MemberDiagnostic::preferenceVotes).sum(),
            allVoters.size(),diagnostics,
            "这些是所选批次基准的当前公开数据，不会改写固定批次。作品数量、偏好投票与按规则计分的样本是不同口径；偏好票不能替代量表或判题分。严格总榜需确认模型归名、完整合规运行信息、每个模型配置在每项达到最低样本，以及基础六领域齐全；多模态纳入后也须达标。补足后由管理员发布新批次。不同基准的参评人数不能相加。平台失败及未完成尝试另按固定批次统计。");
    }
}
