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
    @org.springframework.beans.factory.annotation.Autowired private io.openbenchhub.auth.OperationPolicy policy;
    @org.springframework.beans.factory.annotation.Autowired private io.openbenchhub.storage.ImageSets imageSets;
    private final Db db; private final ComparisonExposureService exposures;
    private final BlindPairs pairs; private final Submissions submissions; private final SubmissionService submissionService;
    private final BenchmarkService benchmarks; private final Evaluations evaluations; private final Assets assets;
    private final Json json; private final Audit audit; private final String previewBase; private final SecureRandom random = new SecureRandom();
    public ReviewService(BlindPairs pairs, Submissions submissions, SubmissionService submissionService, BenchmarkService benchmarks,
        Evaluations evaluations, Assets assets, Json json, Audit audit, Db db, ComparisonExposureService exposures, @Value("${app.preview-base-url}") String previewBase) {
        this.db=db; this.exposures=exposures; this.pairs = pairs; this.submissions = submissions; this.submissionService = submissionService; this.benchmarks = benchmarks;
        this.evaluations = evaluations; this.assets = assets; this.json = json; this.audit = audit; this.previewBase = previewBase.replaceAll("/+$", "");
    }
    public enum Choice { LEFT, RIGHT, TIE, ABSTAIN }
    public record VoteInput(@NotNull Choice choice) {}
    public record BlindImage(String id,int width,int height,String displayUrl,String thumbUrl) {}
    public record BlindArtifact(@Schema(nullable = true) String textContent, @Schema(nullable = true) String previewUrl, boolean downloadableFileOnly,
        @Schema(nullable=true) @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) List<BlindImage> images) {}
    public record PairView(String id, String versionId, Instant expiresAt, BlindArtifact left, BlindArtifact right, String provenanceNotice, boolean rankingEligible) {}
    public record ComparisonStatus(boolean supported, boolean canParticipate, String code, String message, int availableSubmissions) {}
    private record ComparisonOptions(ComparisonStatus status, BenchmarkSpec spec, List<Submission> candidates, List<BlindPair> previous, int publishedCount, int ownedCount) {}
    public enum ComparisonMode { ANONYMOUS, COMMUNITY }
    public record RoundInput(@NotNull ComparisonMode mode) {}
    public record QuickInput(@Pattern(regexp="[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}") @Schema(nullable=true) String avoidVersionId) {}
    public record QuickView(String code, String message, @Schema(nullable=true) String versionId,
        @Schema(nullable=true) RoundView round, @Schema(nullable=true) String communityVersionId) {}
    public record VoteView(String pairId, Choice choice, Instant votedAt, @Schema(nullable=true) String roundId) {}
    public record RevealedArtifact(boolean available, @Schema(nullable=true) String submissionId, @Schema(nullable=true) String model,
        @Schema(nullable=true) String modelIdentityId, @Schema(nullable=true) String previewUrl, @Schema(nullable=true) String textContent,
        @Schema(nullable=true) List<BlindImage> images) {}
    public record RevealedPair(String pairId, @Schema(nullable=true) Choice choice, @Schema(nullable=true) Instant votedAt, RevealedArtifact left, RevealedArtifact right) {}
    public record RoundView(String id, String versionId, ComparisonMode mode, String status, int maxPairs, int completedPairs,
        int issuedPairs, boolean canContinue, String message, @Schema(nullable=true) PairView pair, @Schema(nullable=true) VoteView vote,
        List<RevealedPair> results) {}
    private static final int MAX_PAIRS=5;
    public record Rating(@NotNull @DecimalMin("0") @DecimalMax("100") BigDecimal score, @NotBlank @Size(max = 3000) String evidence) {}
    public enum ReviewStatus { COMPLETED, UNVERIFIABLE }
    public record RubricInput(@NotNull ReviewStatus status, @NotNull @Size(max = 20) Map<String, @Valid Rating> ratings,
        @NotBlank @Size(max = 4000) String note) {}
    public record EvaluationView(String id, String method, String rubricHash, String status, @Schema(nullable = true) BigDecimal score,
        com.fasterxml.jackson.databind.JsonNode details, Instant createdAt, @Schema(nullable=true) String supersedesId, boolean current, boolean authoredByMe) {}
    public record ArtifactCount(String submissionId, int wins, int losses, int ties, int abstentions) {}
    public record Statistics(String versionId, String interpretation, int completedVotes, int uniqueVoters, List<ArtifactCount> artifacts) {}

    @Transactional public PairView issue(Actor actor, String versionId) {
        policy.active(actor); return issue(actor,versionId,ComparisonMode.ANONYMOUS); }
    @Transactional public PairView issue(Actor actor, String versionId, ComparisonMode mode) {
        policy.active(actor);
        var round=startRound(actor,versionId,mode);
        if (round.vote()!=null) round=nextRound(actor,round.id());
        if (round.pair()!=null && round.vote()==null) return round.pair();
        var status=comparisonStatus(actor,versionId,mode);
        throw new ApiException(HttpStatus.CONFLICT,status.canParticipate()?"NO_NEW_PAIRS":status.code(),round.message());
    }
    public ComparisonStatus comparisonStatus(Actor actor, String versionId) { return comparisonStatus(actor,versionId,ComparisonMode.ANONYMOUS); }
    public ComparisonStatus comparisonStatus(Actor actor, String versionId, ComparisonMode mode) {
        return comparisonOptions(actor,versionId,mode).status;
    }
    private ComparisonOptions comparisonOptions(Actor actor, String versionId, ComparisonMode mode) {
        return comparisonOptions(actor,versionId,mode,mode==ComparisonMode.ANONYMOUS ? exposures.known(actor) : Set.of());
    }
    private ComparisonOptions comparisonOptions(Actor actor, String versionId, ComparisonMode mode, Set<String> known) {
        var spec = benchmarks.spec(benchmarks.published(versionId));
        if (spec.kind() == BenchmarkSpec.Kind.EXTERNAL_INDEX || spec.output().kind() == BenchmarkSpec.OutputKind.FILES)
            return new ComparisonOptions(new ComparisonStatus(false,false,"UNSUPPORTED_COMPARISON",
                "此基准暂不支持在线对比；目前支持站内文本、网页和图片作品。",0),spec,List.of(),List.of(),0,0);
        var published=submissions.findByVersionIdAndStatusOrderByCreatedAtAsc(versionId,"SEALED").stream().filter(this::previewable).toList();
        int owned=(int)published.stream().filter(s->actor!=null && s.ownerId.equals(actor.id())).count();
        var candidates=published.stream().filter(s->!known.contains(exposures.key(s))).toList();
        var previous=actor==null?List.<BlindPair>of():pairs.findByUserIdAndVersionId(actor.id(),versionId);
        String code,message;
        if (published.size()<2) { code="INSUFFICIENT_COMPARABLE_SUBMISSIONS"; message="至少需要两份已发布、可在线预览的作品才能开始对比。"; }
        else if (candidates.size()<2) {
            code="NO_UNSEEN_PAIRS";
            message=owned==published.size()
                ? "这 "+owned+" 份可预览作品均由你上传，匿名模式没有可用候选。你仍可参加社区对比。"
                : "本人上传或已知道来源的作品会被排除；当前剩余 "+candidates.size()+" 份未见作品，至少需要两份。你可以选择社区对比，或等新作品加入。";
        }
        else {
            Set<String> unavailable=new HashSet<>(); previous.stream().filter(p->p.choice!=null).forEach(p->unavailable.add(p.pairKey));
            boolean compatible=false,unvoted=false;
            for(int i=0;i<candidates.size();i++) for(int j=i+1;j<candidates.size();j++) {
                var left=candidates.get(i);var right=candidates.get(j);
                if(!left.provenance.equals(right.provenance)||exposures.key(left).equals(exposures.key(right))) continue;
                compatible=true; if(!unavailable.contains(pairKey(left,right))) unvoted=true;
            }
            // A currently issued pair remains resumable even if no further pair is available.
            if(actor!=null) for(var p:previous) if(p.choice==null && p.roundId!=null && roundActive(p.roundId) && mode==roundMode(p.roundId)
                && visible(p) && !votedElsewhere(p) && !known.contains(exposures.key(submissions.findById(p.leftId).orElseThrow()))
                && !known.contains(exposures.key(submissions.findById(p.rightId).orElseThrow()))) unvoted=true;
            if(!compatible){code="NO_COMPATIBLE_PAIRS";message="暂时没有可配对的不同作品：用户上传与平台运行的作品分开比较。";}
            else if(!unvoted){code="NO_NEW_PAIRS";message="你已完成当前可参与的组合；可查看本轮结果或等待新作品。";}
            else if(actor==null){code="LOGIN_REQUIRED";message="登录后即可开始匿名对比；自己的作品可以在社区对比中评价。";}
            else {code="READY";message=mode==ComparisonMode.ANONYMOUS?"本轮最多五组，结束本轮后再揭晓模型。":"社区对比可包含已知来源及自己的作品，仅记录社区偏好。";}
        }
        return new ComparisonOptions(new ComparisonStatus(true,code.equals("READY"),code,message,candidates.size()),spec,candidates,previous,published.size(),owned);
    }

    /** Match within the account lock. Reading eligibility never creates empty rounds or reveals identities. */
    @Transactional public QuickView quickStart(Actor actor, QuickInput input) {
        policy.active(actor);
        exposures.lockUser(actor);
        var published=db.jdbc.queryForList("""
            select v.id,v.benchmark_id from benchmark_versions v join benchmarks b on b.id=v.benchmark_id
            where v.status='PUBLISHED' and b.active=true order by v.published_at desc,v.id desc
            """);
        var families=new LinkedHashMap<String,List<String>>();
        String avoidFamily=null;
        for(var v:published) {
            String vid=Db.str(v,"id"),family=Db.str(v,"benchmark_id");
            families.computeIfAbsent(family,k->new ArrayList<>()).add(vid);
            if(vid.equals(input.avoidVersionId())) avoidFamily=family;
        }
        var active=new LinkedHashMap<String,Map<String,Object>>();
        for(var r:db.jdbc.queryForList("""
            select r.* from comparison_rounds r join benchmark_versions v on v.id=r.version_id
            join benchmarks b on b.id=v.benchmark_id where r.user_id=? and r.mode='ANONYMOUS'
            and r.status='ACTIVE' and v.status='PUBLISHED' and b.active=true order by r.created_at,r.id
            """,actor.id())) active.putIfAbsent(Db.str(r,"version_id"),r);
        Set<String> known=exposures.known(actor);
        Map<String,ComparisonOptions> options=new HashMap<>();
        var shuffled=new ArrayList<>(families.keySet());Collections.shuffle(shuffled,random);
        // Try other families first when explicitly continuing from a revealed round.
        for(int pass=0;pass<(avoidFamily==null?1:2);pass++) {
            Set<String> familyIds=new HashSet<>();
            for(String family:shuffled) if(avoidFamily==null || (pass==1)==family.equals(avoidFamily)) familyIds.add(family);
            for(var r:active.values()) {
                String vid=Db.str(r,"version_id");
                if(familyIds.stream().noneMatch(f->families.get(f).contains(vid))) continue;
                var o=options.computeIfAbsent(vid,k->comparisonOptions(actor,k,ComparisonMode.ANONYMOUS,known));
                var resumed=quickExisting(actor,r,o);
                if(resumed!=null) return new QuickView("RESUMED","已恢复你可继续投票的匿名轮次。",vid,resumed,null);
            }
            for(String family:shuffled) {
                if(!familyIds.contains(family)) continue;
                for(String vid:families.get(family)) {
                    var o=options.computeIfAbsent(vid,k->comparisonOptions(actor,k,ComparisonMode.ANONYMOUS,known));
                    if(active.containsKey(vid) || !o.status.canParticipate() || !hasNext(o,List.of())) continue;
                    var round=startRound(actor,vid,ComparisonMode.ANONYMOUS);
                    return new QuickView("MATCHED","已找到你可以参加的匿名对比。",vid,round,null);
                }
            }
        }
        String community=null;
        communitySearch: for(String family:shuffled) for(String vid:families.get(family)) {
            if(comparisonOptions(actor,vid,ComparisonMode.COMMUNITY,Set.of()).status.canParticipate()) {community=vid;break communitySearch;}
        }
        var comparable=options.values().stream().filter(o->o.status.supported() && o.publishedCount>=2).toList();
        String code,message;
        if(comparable.isEmpty()) {code="INSUFFICIENT_COMPARABLE_SUBMISSIONS";message="暂时没有足够的已发布、可在线预览作品供你进行匿名对比。";}
        else if(comparable.stream().allMatch(o->o.ownedCount==o.publishedCount)) {code="OWN_SUBMISSIONS_EXCLUDED";message="当前可对比作品均由你上传，匿名模式没有可用候选。你仍可参加社区对比。";}
        else if(comparable.stream().allMatch(o->o.status.code().equals("NO_COMPATIBLE_PAIRS"))) {code="NO_COMPATIBLE_PAIRS";message="当前作品内容重复或来源类型不同，暂时没有可匿名配对的组合。";}
        else if(comparable.stream().allMatch(o->o.status.code().equals("NO_NEW_PAIRS") || o.status.canParticipate())) {code="NO_NEW_PAIRS";message="你已完成当前可参与的匿名组合，或已有轮次等待结束。可返回原轮次查看进度，或等新作品加入。";}
        else {code="NO_UNSEEN_PAIRS";message="本人上传及已知道来源的作品已排除，暂时没有足够的未见作品供你匿名对比。";}
        return new QuickView(code,message,null,null,community);
    }
    private RoundView quickExisting(Actor actor,Map<String,Object> round,ComparisonOptions options) {
        if(!options.status.supported()) return null;
        var history=roundPairs(Db.str(round,"id"));
        if(!history.isEmpty()) {
            var current=history.getLast();
            if(current.choice==null && renewCurrent(actor,round,current)) return roundView(actor,round);
        }
        if(!hasNext(options,history)) return null;
        allocate(actor,round,options,history);
        return roundView(actor,round);
    }
    @Transactional public RoundView startRound(Actor actor,String versionId,ComparisonMode mode) {
        policy.active(actor);
        exposures.lockUser(actor);
        var options=comparisonOptions(actor,versionId,mode);
        if(!options.status.supported()) throw new ApiException(HttpStatus.CONFLICT,options.status.code(),options.status.message());
        var existing=db.jdbc.queryForList("select * from comparison_rounds where user_id=? and version_id=? and mode=? and status='ACTIVE' order by created_at,id",actor.id(),versionId,mode.name());
        Map<String,Object> round;
        if(!existing.isEmpty()) round=existing.getFirst();
        else {
            String id=Db.id();db.jdbc.update("insert into comparison_rounds(id,user_id,version_id,mode,status,created_at) values(?,?,?,?,'ACTIVE',?)",id,actor.id(),versionId,mode.name(),Db.now());
            round=ownedRound(actor,id);
        }
        var history=roundPairs(Db.str(round,"id"));
        if(history.isEmpty()) allocate(actor,round,options,history);
        else renewCurrent(actor,round,history.getLast());
        return roundView(actor,round);
    }
    @Transactional public RoundView round(Actor actor,String id) {
        policy.active(actor);
        exposures.lockUser(actor);return roundView(actor,ownedRound(actor,id));
    }
    @Transactional public RoundView nextRound(Actor actor,String id) {
        policy.active(actor);
        exposures.lockUser(actor);var round=ownedRound(actor,id);requireOpen(round);
        var history=roundPairs(id);
        if(!history.isEmpty() && history.getLast().choice==null && renewCurrent(actor,round,history.getLast())) return roundView(actor,round);
        allocate(actor,round,comparisonOptions(actor,Db.str(round,"version_id"),ComparisonMode.valueOf(Db.str(round,"mode"))),history);
        return roundView(actor,round);
    }
    @Transactional public RoundView revealRound(Actor actor,String id) {
        policy.active(actor);
        exposures.lockUser(actor);var round=ownedRound(actor,id);
        if("ACTIVE".equals(Db.str(round,"status"))) {
            for(var pair:roundPairs(id)) {
                // Even an unvoted pair has already been shown. Reveal it as 未投票 and
                // remember both identities, including subsequently hidden artifacts.
                exposures.record(actor,submissions.findById(pair.leftId).orElseThrow(),"ROUND_REVEAL");
                exposures.record(actor,submissions.findById(pair.rightId).orElseThrow(),"ROUND_REVEAL");
            }
            db.jdbc.update("update comparison_rounds set status='REVEALED',revealed_at=? where id=?",Db.now(),id);
            audit.record(actor.id(),"COMPARISON_ROUND_REVEALED",id,Db.str(round,"mode"));
            round=ownedRound(actor,id);
        }
        return roundView(actor,round);
    }
    private Map<String,Object> ownedRound(Actor actor,String id) {
        var round=db.one("select * from comparison_rounds where id=?",id);
        if(!actor.id().equals(Db.str(round,"user_id"))) throw ApiException.forbidden();
        benchmarks.published(Db.str(round,"version_id"));return round;
    }
    private void requireOpen(Map<String,Object> round) {
        if(!"ACTIVE".equals(Db.str(round,"status"))) throw new ApiException(HttpStatus.CONFLICT,"ROUND_CLOSED","本轮已经揭晓，请开始新一轮。");
    }
    private boolean roundActive(String id) {return "ACTIVE".equals(Db.str(db.one("select status from comparison_rounds where id=?",id),"status"));}
    private ComparisonMode roundMode(String id) {return ComparisonMode.valueOf(Db.str(db.one("select mode from comparison_rounds where id=?",id),"mode"));}
    private List<BlindPair> roundPairs(String id) {return pairs.findByRoundIdOrderByRoundPositionAsc(id);}
    private boolean sourceUnknown(Actor actor,BlindPair pair) {
        var known=exposures.known(actor);
        return !known.contains(exposures.key(submissions.findById(pair.leftId).orElseThrow()))
            && !known.contains(exposures.key(submissions.findById(pair.rightId).orElseThrow()));
    }
    private boolean usable(Actor actor,Map<String,Object> round,BlindPair pair) {
        return visible(pair) && (pair.choice!=null || !votedElsewhere(pair)) && (!"ANONYMOUS".equals(Db.str(round,"mode")) || pair.choice!=null || sourceUnknown(actor,pair));
    }
    private boolean votedElsewhere(BlindPair pair) {
        return db.jdbc.queryForObject("select count(*) from blind_pairs where user_id=? and version_id=? and pair_key=? and choice is not null and id<>?",
            Integer.class,pair.userId,pair.versionId,pair.pairKey,pair.id)>0;
    }
    private boolean renewCurrent(Actor actor,Map<String,Object> round,BlindPair pair) {
        if(!usable(actor,round,pair)) return false;
        if(pair.expiresAt.isBefore(Instant.now())) {pair.expiresAt=Instant.now().plus(30,ChronoUnit.MINUTES);pairs.saveAndFlush(pair);}
        return true;
    }
    private List<Submission> unused(ComparisonOptions options,List<BlindPair> history) {
        Set<String> used=new HashSet<>();
        for(var p:history) { used.add(exposures.key(submissions.findById(p.leftId).orElseThrow()));used.add(exposures.key(submissions.findById(p.rightId).orElseThrow())); }
        return options.candidates.stream().filter(s->!used.contains(exposures.key(s))).toList();
    }
    private boolean availableCombination(Submission left,Submission right,ComparisonOptions options) {
        return left.provenance.equals(right.provenance) && !exposures.key(left).equals(exposures.key(right))
            && options.previous.stream().noneMatch(p->p.pairKey.equals(pairKey(left,right)) && p.choice!=null);
    }
    private boolean hasNext(ComparisonOptions options,List<BlindPair> history) {
        if(history.size()>=MAX_PAIRS) return false;
        var available=unused(options,history);
        for(int i=0;i<available.size();i++) for(int j=i+1;j<available.size();j++) if(availableCombination(available.get(i),available.get(j),options)) return true;
        return false;
    }
    private void allocate(Actor actor,Map<String,Object> round,ComparisonOptions options,List<BlindPair> history) {
        if(history.size()>=MAX_PAIRS) return;
        var shuffled=new ArrayList<>(unused(options,history));Collections.shuffle(shuffled,random);
        for(int i=0;i<shuffled.size();i++) for(int j=i+1;j<shuffled.size();j++) {
            var left=shuffled.get(i);var right=shuffled.get(j);if(!availableCombination(left,right,options)) continue;
            var pair=options.previous.stream().filter(p->p.pairKey.equals(pairKey(left,right)) && p.roundId==null && p.choice==null).findFirst().orElseGet(BlindPair::new);
            pair.userId=actor.id();pair.versionId=Db.str(round,"version_id");pair.leftId=left.id;pair.rightId=right.id;pair.pairKey=pairKey(left,right);
            pair.roundId=Db.str(round,"id");pair.roundPosition=history.size()+1;
            pair.rankingEligible="ANONYMOUS".equals(Db.str(round,"mode")) && rankingEligible(left,right,options.spec);
            pair.expiresAt=Instant.now().plus(30,ChronoUnit.MINUTES);pairs.saveAndFlush(pair);return;
        }
    }
    private RoundView roundView(Actor actor,Map<String,Object> round) {
        String id=Db.str(round,"id"),versionId=Db.str(round,"version_id"),status=Db.str(round,"status");
        var mode=ComparisonMode.valueOf(Db.str(round,"mode"));var history=roundPairs(id);
        int completed=(int)history.stream().filter(p->p.choice!=null).count();
        if(status.equals("REVEALED")) return new RoundView(id,versionId,mode,status,MAX_PAIRS,completed,history.size(),false,
            "本轮已结束，以下来源已记入你的已知作品；不会再次进入你的匿名池。",null,null,
            history.stream().map(p->new RevealedPair(p.id,p.choice==null?null:Choice.valueOf(p.choice),p.votedAt,revealed(p.leftId),revealed(p.rightId))).toList());
        var current=history.isEmpty()?null:history.getLast();
        boolean usable=current!=null && usable(actor,round,current) && current.expiresAt.isAfter(Instant.now());
        boolean next=hasNext(comparisonOptions(actor,versionId,mode),history);
        String message=history.isEmpty()?comparisonStatus(actor,versionId,mode).message():history.size()>=MAX_PAIRS?"本轮已到五组，可结束本轮并查看模型。":next?"逐组投票，结束本轮后统一揭晓。":"本轮暂无更多未重复的组合，可结束本轮查看模型。";
        if(current!=null && !usable) message="当前组合已过期、不可用或来源已知。已记录的投票保留，可尝试下一组或结束本轮。";
        return new RoundView(id,versionId,mode,status,MAX_PAIRS,completed,history.size(),next,message,
            usable?pairView(current):null,current!=null&&current.choice!=null?voteView(current):null,List.of());
    }
    private RevealedArtifact revealed(String id) {
        var submission=submissions.findById(id).orElse(null);
        if(submission==null||!submission.status.equals("SEALED")) return new RevealedArtifact(false,null,null,null,null,null,null);
        var view=submissionService.view(submission,false);
        return new RevealedArtifact(true,id,view.modelIdentity()==null?view.run().model():view.modelIdentity().displayName(),
            view.modelIdentity()==null?null:view.modelIdentity().id(),view.previewUrl(),view.textContent(),imageList(submission,previewBase+"/submissions/"+id+"/site/"));
    }
    private String pairKey(Submission left, Submission right) { return left.id.compareTo(right.id)<0?left.id+":"+right.id:right.id+":"+left.id; }
    private boolean previewable(Submission submission) {
        return submission.textContent!=null&&!submission.textContent.isBlank()
            || submission.assetId!=null&&assets.findById(submission.assetId).map(a->a.staticSite||imageSets.info(a.id)!=null).orElse(false);
    }
    private boolean rankingEligible(Submission left, Submission right, BenchmarkSpec spec) {
        if (spec.evaluation().mode() != BenchmarkSpec.EvaluationMode.HUMAN_PAIRWISE || !comparable(left,spec) || !comparable(right,spec)) return false;
        if (left.provenance.equals("SELF_REPORTED") && left.ownerId.equals(right.ownerId)) return false;
        return left.provenance.equals(right.provenance) && Objects.equals(json.read(left.runConfigJson,RunConfig.class).attempts(),json.read(right.runConfigJson,RunConfig.class).attempts());
    }
    public PairView detail(Actor actor, String id) { var pair = ownedPair(actor, id); requireActive(pair); return pairView(pair); }
    @Transactional public VoteView vote(Actor actor, String id, Choice choice) {
        policy.active(actor);
        exposures.lockUser(actor);
        var pair = pairs.lock(id).orElseThrow(ApiException::missing);
        if (!pair.userId.equals(actor.id())) throw ApiException.forbidden();
        if (pair.choice != null) {
            if (!pair.choice.equals(choice.name())) throw ApiException.conflict("Vote is already sealed");
            return voteView(pair);
        }
        requireActive(pair);
        if(votedElsewhere(pair)) throw new ApiException(HttpStatus.CONFLICT,"PAIR_ALREADY_VOTED","你已在另一轮对这一组作品投票，请换一组或结束本轮。");
        if(pair.roundId==null) throw new ApiException(HttpStatus.CONFLICT,"LEGACY_PAIR_RESTART","请重新进入对比页，开始一轮新的匿名对比。");
        if(roundMode(pair.roundId)==ComparisonMode.ANONYMOUS && !sourceUnknown(actor,pair))
            throw new ApiException(HttpStatus.CONFLICT,"PAIR_SOURCE_KNOWN","此组有作品的来源已知，请换一组或结束本轮。");
        policy.consume(actor,io.openbenchhub.auth.OperationPolicy.Operation.VOTE,1);
        pair.choice = choice.name(); pair.votedAt = Instant.now().truncatedTo(ChronoUnit.MICROS); pairs.saveAndFlush(pair);
        audit.record(actor.id(), "PAIR_VOTED", id, pair.choice); return voteView(pair);
    }
    public Submission previewSubmission(String pairId, String slot) {
        var pair = pairs.findById(pairId).orElseThrow(ApiException::missing); requireActive(pair);
        if (!Set.of("left", "right").contains(slot)) throw ApiException.missing();
        return submissionService.publicSubmission(slot.equals("left") ? pair.leftId : pair.rightId);
    }
    @Transactional public EvaluationView rubric(Actor actor, String submissionId, RubricInput input) {
        policy.active(actor); return rubricRecord(actor,submissionId,input,null); }
    @Transactional public EvaluationView correction(Actor actor,String evaluationId,RubricInput input) {
        policy.active(actor);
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
        audit.record(actor.id(), "RUBRIC_REVIEW_RECORDED", submission.id, evaluation.id); return evaluationView(evaluation, actor);
    }
    public List<EvaluationView> evaluations(String id, Actor actor) {
        submissionService.readable(id, actor); return evaluations.findBySubmissionIdOrderByCreatedAtAsc(id).stream().map(e -> evaluationView(e, actor)).toList();
    }
    public Statistics statistics(String versionId) {
        benchmarks.published(versionId); var available = submissions.findByVersionIdAndStatusOrderByCreatedAtAsc(versionId, "SEALED");
        var counts = new LinkedHashMap<String, int[]>(); available.forEach(s -> counts.put(s.id, new int[4]));
        Set<String> voters = new HashSet<>(); int completed = 0;
        for (var pair : pairs.activeVoterStatistics(versionId)) {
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
        return new Statistics(versionId, "每票提交即保存，中途退出仍有效。作品偏好榜即时汇总有效对比；只有满足基准评分规则和可比条件的证据才用于按基准规则计分的成绩。", completed, voters.size(),
            counts.entrySet().stream().map(e -> new ArtifactCount(e.getKey(), e.getValue()[0], e.getValue()[1], e.getValue()[2], e.getValue()[3])).toList());
    }
    private boolean comparable(Submission s, BenchmarkSpec spec) {
        var run = json.read(s.runConfigJson, RunConfig.class);
        return run.comparable(spec);
    }
    private boolean visible(BlindPair pair) {
        var left=submissions.findById(pair.leftId).orElse(null);var right=submissions.findById(pair.rightId).orElse(null);
        return left!=null && right!=null && left.status.equals("SEALED") && right.status.equals("SEALED") && left.provenance.equals(right.provenance)
            ;
    }
    private BlindPair ownedPair(Actor actor, String id) {
        var pair = pairs.findById(id).orElseThrow(ApiException::missing);
        if (!pair.userId.equals(actor.id())) throw ApiException.forbidden(); return pair;
    }
    private void requireActive(BlindPair pair) {
        if(pair.roundId!=null && !roundActive(pair.roundId)) throw new ApiException(HttpStatus.CONFLICT,"ROUND_CLOSED","本轮已经揭晓，请开始新一轮。");
        if (pair.expiresAt.isBefore(Instant.now())) throw new ApiException(HttpStatus.GONE, "PAIR_EXPIRED", "Pair has expired");
        benchmarks.published(pair.versionId); if (!visible(pair)) throw ApiException.missing();
    }
    private PairView pairView(BlindPair pair) {
        return new PairView(pair.id, pair.versionId, pair.expiresAt, artifact(pair, "left", pair.leftId), artifact(pair, "right", pair.rightId),
            (pair.rankingEligible ? "这组作品满足基本可比条件；投票能否形成正式成绩，还取决于模型身份、样本量和比较覆盖。" : "这组投票计入作品偏好榜，不计入按基准规则计分的成绩。运行信息可以留空。")
                + " 本轮结束前隐藏模型和上传者；作品本身或站外浏览仍可能透露来源，不代表严格双盲。", pair.rankingEligible);
    }
    private BlindArtifact artifact(BlindPair pair, String slot, String id) {
        var submission = submissions.findById(id).orElseThrow();
        boolean site = submission.assetId != null && assets.findById(submission.assetId).orElseThrow().staticSite;
        var images=imageList(submission,previewBase+"/pairs/"+pair.id+"/"+slot+"/");
        return new BlindArtifact(submission.textContent, site ? previewBase + "/pairs/" + pair.id + "/" + slot + "/index.html" : null, submission.assetId != null && !site && images==null,images);
    }
    private List<BlindImage> imageList(Submission submission,String prefix){
        if(submission.assetId==null||imageSets.info(submission.assetId)==null)return null;
        return imageSets.manifest(submission.assetId).items().stream().map(i->new BlindImage(i.id(),i.width(),i.height(),prefix+"images/"+i.id()+".webp",prefix+"images/"+i.id()+"-thumb.webp")).toList();
    }
    private VoteView voteView(BlindPair pair) { return new VoteView(pair.id, Choice.valueOf(pair.choice), pair.votedAt, pair.roundId); }
    private EvaluationView evaluationView(Evaluation e, Actor actor) { return new EvaluationView(e.id, e.method, e.rubricHash, e.status, e.score, json.tree(e.detailsJson), e.createdAt, e.supersedesId, !evaluations.existsBySupersedesId(e.id), actor != null && actor.id().equals(e.evaluatorId)); }
}
