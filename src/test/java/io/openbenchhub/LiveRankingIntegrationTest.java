package io.openbenchhub;

import io.openbenchhub.auth.Actor;
import io.openbenchhub.benchmark.*;
import io.openbenchhub.common.*;
import io.openbenchhub.controlled.SuiteService;
import io.openbenchhub.model.ModelIdentityService;
import io.openbenchhub.ranking.*;
import io.openbenchhub.submission.RunConfig;
import java.math.BigDecimal;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import static io.openbenchhub.common.Db.*;
import static io.openbenchhub.ranking.RankingService.Track.*;
import static io.openbenchhub.ranking.PreferenceRankingService.Source.ALL;
import static io.openbenchhub.ranking.PreferenceRankingService.Source.ANONYMOUS;
import static io.openbenchhub.ranking.LiveRankingService.Scope.*;
import static io.openbenchhub.ranking.LiveRankingService.Metric.*;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Synthetic fixtures are isolated in real MySQL and rolled back after each test. */
@SpringBootTest @AutoConfigureMockMvc @ActiveProfiles("test") @Transactional
class LiveRankingIntegrationTest {
    @Autowired Db db; @Autowired Json json; @Autowired LiveRankingService live;
    @Autowired RankingService historical; @Autowired SuiteService suites;
    @Autowired ModelIdentityService models; @Autowired MockMvc mvc;
    @Autowired jakarta.persistence.EntityManager entityManager;
    @Autowired io.openbenchhub.auth.AuthService auth;
    @BeforeEach void isolateExistingDevelopmentFixtures(){db.jdbc.update("update benchmarks set active=false");}

    private Actor user(boolean admin){String id=id();db.jdbc.update("insert into user_accounts(id,created_at,login,password_hash,role,disabled,display_name) values (?,?,?,?,?,false,'Synthetic fixture')",id,now(),"live-"+id,"unused-fixture",admin?"ADMIN":"USER");return new Actor(id,"fixture",admin?"ADMIN":"USER");}
    private String version(String category,boolean pair){var owner=user(false);String family=id(),v=id();
        var spec=new BenchmarkSpec("Synthetic live ranking fixture","Never a real model score",BenchmarkSpec.Category.valueOf(category),BenchmarkSpec.Kind.HOSTED,"Fixture task","CC0-1.0","test",null,null,List.of("test-fixture"),List.of(),new BenchmarkSpec.Output(BenchmarkSpec.OutputKind.TEXT,List.of()),new BenchmarkSpec.Permissions(false,false,false,List.of()),new BenchmarkSpec.Limits(100,1,1000),new BenchmarkSpec.EvaluationRule(pair?BenchmarkSpec.EvaluationMode.HUMAN_PAIRWISE:BenchmarkSpec.EvaluationMode.HUMAN_RUBRIC,pair?List.of():List.of(new BenchmarkSpec.Criterion("quality","Quality","Fixture criterion",new BigDecimal("100"))),"Fixture rules"));
        db.jdbc.update("insert into benchmarks values (?,?,?,?,true)",family,now(),owner.id(),"live-"+family);
        db.jdbc.update("insert into benchmark_versions(id,created_at,benchmark_id,number,status,title,category,kind,spec_json,manifest_hash,review_note,published_at,revision) values (?,?,?,'1.0.0','PUBLISHED',?,?,'HOSTED',?,?, '',?,0)",v,now(),family,spec.title(),category,json.write(spec),Json.hash(v),now());return v;
    }
    private String family(String v){return str(db.one("select benchmark_id from benchmark_versions where id=?",v),"benchmark_id");}
    private String next(String v){String id=id();db.jdbc.update("insert into benchmark_versions(id,created_at,benchmark_id,number,status,title,category,kind,spec_json,manifest_hash,review_note,published_at,revision) select ?,?,benchmark_id,'2.0.0',status,title,category,kind,spec_json,?,review_note,?,0 from benchmark_versions where id=?",id,now(),Json.hash(id),java.sql.Timestamp.from(java.time.Instant.now().plusSeconds(1)),v);return id;}
    private RunConfig complete(String model){return new RunConfig(model,"fixture","Agent","v1",1,false,false,10,100,"Synthetic fixture");}
    private String artifact(Actor owner,String v,RunConfig run,Double score,boolean confirmed){String id=id();db.jdbc.update("insert into submissions(id,created_at,version_id,owner_id,status,idempotency_key,request_hash,content_hash,run_config_json,provenance,leaderboard_eligibility,text_content,sealed_at,moderation_note,revision) values (?,?,?,?,'SEALED',?,?,?,?,'SELF_REPORTED','COMMUNITY_ONLY','Synthetic artifact',?,'',0)",id,now(),v,owner.id(),id,Json.hash(id),Json.hash(id),json.write(run),now());
        if(confirmed&&models.resolve(run.model(),run.provider(),null).model()==null)models.create(user(true),new ModelIdentityService.Input(run.model(),"fixture","v1","","Synthetic fixture",null,"CONFIRMED","Synthetic fixture"));
        models.assign(owner,id,run.model(),run.provider(),null);if(score!=null)evaluate(id,v,score,null);return id;
    }
    private String artifact(String v,String model,Double score){return artifact(user(false),v,complete(model),score,true);}
    private String minimal(String v,String model){return artifact(user(false),v,new RunConfig(model,null,null,null,null,null,null,null,null,null),null,false);}
    private String evaluate(String s,String v,Double score,String prior){String id=id();db.jdbc.update("insert into evaluations(id,created_at,submission_id,version_id,evaluator_id,method,rubric_hash,status,score,details_json,supersedes_id,review_round) values (?,?,?,?,?,'HUMAN_RUBRIC_V1',?,?,?,'{}',?,?)",id,now(),s,v,"fixture-reviewer",Json.hash(v),score==null?"UNVERIFIABLE":"COMPLETED",score,prior,prior==null?0:1);return id;}
    private void vote(Actor voter,String v,String a,String b,String choice,boolean eligible){db.jdbc.update("insert into blind_pairs(id,created_at,user_id,version_id,left_id,right_id,pair_key,expires_at,choice,voted_at,ranking_eligible,revision) values (?,?,?,?,?,?,?,?,?,?,?,0)",id(),now(),voter.id(),v,a,b,a+":"+b,now(),choice,now(),eligible);}
    private List<Actor> votes(String v,String a,String b,String choice){var voters=new ArrayList<Actor>();for(int n=0;n<3;n++){var voter=user(false);voters.add(voter);vote(voter,v,a,b,choice,false);}return voters;}
    private LiveRankingService.LiveBoard board(){return live.board(GLOBAL,null,COMMUNITY,PREFERENCE,ALL);}
    private LiveRankingService.LiveRow row(LiveRankingService.LiveBoard b,String name){return b.entries().stream().filter(r->r.model().equals(name)).findFirst().orElseThrow();}
    private String suite(int minimum,SuiteService.Member... members){var admin=user(true);var suite=suites.create(admin,new SuiteService.SuiteInput("live-"+id(),"1.0.0","Synthetic collection",List.of(members),minimum));suites.publish(admin,suite.id());return suite.id();}

    @Test void thirdDistinctVoterAutomaticallyRanksOneDomainWithoutIdentityConfirmationOrPublication()throws Exception{
        String v=version("FRONTEND",true),a=minimal(v,"Pending Model A"),b=minimal(v,"Pending Model B");
        var voter=user(false);vote(voter,v,a,b,"LEFT",false);for(int n=0;n<5;n++)vote(voter,v,minimal(v,"Pending Model A"),minimal(v,"Pending Model B"),"LEFT",false);
        vote(user(false),v,a,b,"LEFT",false);assertThat(board().entries()).isEmpty();
        assertThat(live.pool(user(true),COMMUNITY,PREFERENCE,ALL).getFirst().state()).isEqualTo("WAITING_SAMPLES");
        vote(user(false),v,a,b,"LEFT",false);var result=board();var first=row(result,"Pending Model A");
        assertThat(first.rank()).isEqualTo(1);assertThat(first.observedScore()).isEqualTo(100);
        assertThat(first.score()).isCloseTo(76.3397459622,within(1e-8));
        assertThat(first.scoreAdjustment().independentSamples()).isEqualTo(3);
        assertThat(first.parts().getFirst().score()).isEqualTo(100);
        assertThat(first.participants()).isEqualTo(3);assertThat(first.comparisons()).isEqualTo(8);
        assertThat(first.modelStatus()).isEqualTo("PENDING");assertThat(first.coveredBenchmarks()).isEqualTo(1);
        assertThat(first.coveredDomains()).isEqualTo(1);assertThat(first.totalDomains()).isEqualTo(7);
        assertThat(first.domains()).filteredOn(d->!d.category().equals("FRONTEND")).allSatisfy(d->assertThat(d.score()).isNull());
        assertThat(db.jdbc.queryForObject("select count(*) from ranking_snapshots",Integer.class)).isZero();
        mvc.perform(get("/api/v1/rankings/live")).andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store"));
        mvc.perform(get("/api/v1/model-identities/"+first.modelIdentityId()+"/live-ranking")).andExpect(status().isOk()).andExpect(jsonPath("$.entries.length()").value(1));
        assertThat(historical.version(v,COMMUNITY).entries()).isEmpty();
    }
    @Test void candidatesAndTiesAreVisibleOnlyInAdoptedTasksAndSameModelAbstentionsAreIgnored(){
        String v=version("MATH",true),a=minimal(v,"Tie A"),b=minimal(v,"Tie B"),c=minimal(v,"Candidate C");
        votes(v,a,b,"TIE");vote(user(false),v,b,c,"TIE",false);vote(user(false),v,a,a,"LEFT",false);vote(user(false),v,a,c,"ABSTAIN",false);
        String waiting=version("WRITING",true);minimal(waiting,"Waiting only");var result=board();
        assertThat(result.entries()).extracting(LiveRankingService.LiveRow::model).doesNotContain("Waiting only");
        assertThat(row(result,"Tie A").observedScore()).isEqualTo(50);assertThat(row(result,"Tie B").rank()).isEqualTo(1);
        assertThat(row(result,"Candidate C").rank()).isNull();assertThat(row(result,"Candidate C").parts().getFirst().status()).isEqualTo("INSUFFICIENT_SAMPLES");
        assertThat(row(result,"Tie A").participants()).isEqualTo(3);
    }
    @Test void disconnectedGraphsAreWithheldUntilAnActualBridgeVoteConnectsThem(){
        String v=version("FRONTEND",true),a=minimal(v,"Graph A"),b=minimal(v,"Graph B"),c=minimal(v,"Graph C"),d=minimal(v,"Graph D");
        votes(v,a,b,"LEFT");votes(v,c,d,"LEFT");assertThat(board().entries()).isEmpty();
        assertThat(live.pool(user(true),COMMUNITY,PREFERENCE,ALL).getFirst().state()).isEqualTo("DISCONNECTED");
        vote(user(false),v,b,c,"LEFT",false);assertThat(board().entries()).hasSize(4);
        db.jdbc.update("update submissions set run_config_json=? where version_id=?",json.write(complete("Synthetic declaration")),v);
        db.jdbc.update("update blind_pairs set ranking_eligible=true where version_id=? and not(left_id=? and right_id=?)",v,b,c);
        db.jdbc.update("update model_identities m join submission_model_assignments a on a.model_identity_id=m.id join submissions s on s.id=a.submission_id set m.status='CONFIRMED' where s.version_id=?",v);
        assertThat(live.pool(user(true),COMMUNITY,RULE_SCORE,ALL).getFirst().state()).isEqualTo("DISCONNECTED");
    }
    @Test void globalDomainsAndCollectionWeightsUseQualifiedCoverageAndDeduplicateAccounts(){
        String f1=version("FRONTEND",true),f2=version("FRONTEND",true),math=version("MATH",true),missing=version("BACKEND",true);
        var sameVoters=List.of(user(false),user(false),user(false));
        for(var v:List.of(f1,f2,math)){String a=minimal(v,"Coverage A"),b=minimal(v,"Coverage B");for(var voter:sameVoters)vote(voter,v,a,b,v.equals(math)?"RIGHT":"LEFT",false);}
        var global=row(board(),"Coverage A");assertThat(global.observedScore()).isEqualTo(50);assertThat(global.participants()).isEqualTo(3);assertThat(global.coveredDomains()).isEqualTo(2);
        assertThat(global.score()).isCloseTo(32.6794919243,within(1e-8));assertThat(global.scoreAdjustment().independentSamples()).isEqualTo(3);
        String id=suite(3,new SuiteService.Member(f1,1),new SuiteService.Member(math,3),new SuiteService.Member(missing,7));
        var collection=row(live.board(SUITE,id,COMMUNITY,PREFERENCE,ALL),"Coverage A");assertThat(collection.score()).isEqualTo(25);assertThat(collection.totalBenchmarks()).isEqualTo(3);assertThat(collection.coveredBenchmarks()).isEqualTo(2);
        assertThat(collection.observedScore()).isEqualTo(collection.score());assertThat(collection.scoreAdjustment().applied()).isFalse();
        assertThat(collection.parts()).filteredOn(p->p.versionId().equals(missing)).allSatisfy(p->assertThat(p.status()).isEqualTo("MISSING"));
    }
    @Test void olderQualifyingVersionRemainsUntilNewVersionQualifiesAndFamilyCountsOnce(){
        String old=version("FRONTEND",true);votes(old,minimal(old,"Version A"),minimal(old,"Version B"),"LEFT");String newer=next(old);
        assertThat(board().members()).extracting(RankingService.Member::versionId).containsExactly(old);
        votes(newer,minimal(newer,"Version A"),minimal(newer,"Version B"),"RIGHT");
        assertThat(board().members()).extracting(RankingService.Member::versionId).containsExactly(newer);
        assertThat(row(board(),"Version A").score()).isZero();
        db.jdbc.update("update benchmark_versions set status='WITHDRAWN' where id=?",newer);
        assertThat(board().members()).extracting(RankingService.Member::versionId).containsExactly(old);
    }
    @Test void exclusionAndRestorationAreImmediateAuditedAndPersistAcrossVersionsWithoutChangingHistory()throws Exception{
        String v=version("FRONTEND",true);String a=artifact(v,"Moderated A",null),b=artifact(v,"Moderated B",null);votes(v,a,b,"LEFT");var admin=user(true);
        historical.admit(admin,v,new RankingService.PoolInput("live-fixture","Synthetic fixture"));var snapshot=historical.publish(admin,new RankingService.PublishInput("Synthetic historical snapshot",3));
        String frozen=str(db.one("select community_json from ranking_snapshots where id=?",snapshot.id()),"community_json");
        String collection=suite(3,new SuiteService.Member(v,1));long votesBefore=db.jdbc.queryForObject("select count(*) from blind_pairs",Long.class);
        live.exclude(admin,family(v),new LiveRankingService.ExclusionInput(true,"Private moderation reason"));
        assertThat(board().entries()).isEmpty();assertThat(board().excludedBenchmarks()).isEqualTo(1);
        assertThat(live.board(SUITE,collection,COMMUNITY,PREFERENCE,ALL).entries()).isEmpty();
        String newer=next(v);votes(newer,minimal(newer,"New A"),minimal(newer,"New B"),"LEFT");assertThat(board().entries()).isEmpty();
        assertThat(board().explanation()).doesNotContain("Private moderation reason");
        live.exclude(admin,family(v),new LiveRankingService.ExclusionInput(false,"Reviewed and restored"));assertThat(board().entries()).hasSize(2);
        assertThat(db.jdbc.queryForObject("select count(*) from blind_pairs",Long.class)).isEqualTo(votesBefore+3);
        assertThat(str(db.one("select community_json from ranking_snapshots where id=?",snapshot.id()),"community_json")).isEqualTo(frozen);
        entityManager.flush();assertThat(db.jdbc.queryForObject("select count(*) from audit_events where action in ('LIVE_RANKING_EXCLUDED','LIVE_RANKING_RESTORED')",Integer.class)).isEqualTo(2);
        assertThatThrownBy(()->live.exclude(user(false),family(v),new LiveRankingService.ExclusionInput(true,"Unauthorized"))).isInstanceOf(ApiException.class);
        mvc.perform(get("/api/v1/admin/rankings/live/pool")).andExpect(status().isUnauthorized());
    }
    @Test void unavailableOrExcludedSuiteMembersDoNotBreakRemainingRanksOrExposePrivateDefinitions(){
        String a=version("MATH",false),b=version("WRITING",false),c=version("FRONTEND",false);for(int n=0;n<3;n++)artifact(a,"Survivor",80.0);
        String id=suite(3,new SuiteService.Member(a,1),new SuiteService.Member(b,3),new SuiteService.Member(c,2));
        db.jdbc.update("update benchmark_versions set status='WITHDRAWN' where id=?",b);live.exclude(user(true),family(c),new LiveRankingService.ExclusionInput(true,"Private reason"));
        var result=live.board(SUITE,id,COMMUNITY,RULE_SCORE,ALL);var model=row(result,"Survivor");assertThat(model.score()).isEqualTo(80);
        assertThat(model.parts()).extracting(LiveRankingService.LivePart::status).containsExactly("RANKED","UNAVAILABLE","EXCLUDED");
        assertThat(result.members().get(1).slug()).isEmpty();assertThat(result.members().get(1).manifestHash()).isEmpty();
    }
    @Test void ruleScoresRespectContributorsTelemetryConfirmationAndSupersededEvaluation(){
        String v=version("WRITING",false);var owner=user(false);String first=artifact(owner,v,complete("Rule A"),100.0,true);
        for(int n=0;n<4;n++)artifact(owner,v,complete("Rule A"),100.0,true);artifact(v,"Rule A",0.0);
        assertThat(live.board(GLOBAL,null,COMMUNITY,RULE_SCORE,ALL).entries()).isEmpty();artifact(v,"Rule A",50.0);
        var result=live.board(GLOBAL,null,COMMUNITY,RULE_SCORE,ALL);assertThat(row(result,"Rule A").observedScore()).isEqualTo(50);assertThat(row(result,"Rule A").participants()).isEqualTo(3);
        String previous=db.jdbc.queryForObject("select id from evaluations where submission_id=?",String.class,first);evaluate(first,v,0.0,previous);
        assertThat(row(live.board(GLOBAL,null,COMMUNITY,RULE_SCORE,ALL),"Rule A").observedScore()).isCloseTo((80.0+0+50)/3,within(1e-9));
        artifact(user(false),v,new RunConfig("Incomplete",null,null,null,null,null,null,null,null,null),100.0,false);
        assertThat(live.board(GLOBAL,null,COMMUNITY,RULE_SCORE,ALL).entries()).extracting(LiveRankingService.LiveRow::model).doesNotContain("Incomplete");
        db.jdbc.update("update submissions set status='HIDDEN' where id=?",first);assertThat(row(live.board(GLOBAL,null,COMMUNITY,RULE_SCORE,ALL),"Rule A").observedScore()).isEqualTo(50);
    }
    @Test void strictPairwiseUsesActualIndependentVoterAccounts(){
        String v=version("FRONTEND",true),a=artifact(v,"Strict A",null),b=artifact(v,"Strict B",null);
        for(int n=0;n<3;n++)vote(user(false),v,a,b,"LEFT",true);var result=live.board(GLOBAL,null,COMMUNITY,RULE_SCORE,ALL);
        assertThat(row(result,"Strict A").participants()).isEqualTo(3);assertThat(row(result,"Strict A").parts().getFirst().sampleUnit()).isEqualTo("VOTER_ACCOUNTS");
        assertThat(row(result,"Strict A").startedAttempts()).isZero();
        assertThat(row(result,"Strict A").comparisons()).isEqualTo(3);
    }
    @Test void suiteMinimumAboveThreeAppliesPerModelAndDraftSuitesStayPrivate()throws Exception{
        String v=version("FRONTEND",true),a=minimal(v,"Threshold A"),b=minimal(v,"Threshold B");votes(v,a,b,"LEFT");String id=suite(4,new SuiteService.Member(v,1));
        assertThat(live.board(SUITE,id,COMMUNITY,PREFERENCE,ALL).entries()).allSatisfy(r->assertThat(r.rank()).isNull());
        vote(user(false),v,a,b,"LEFT",false);assertThat(live.board(SUITE,id,COMMUNITY,PREFERENCE,ALL).entries()).allSatisfy(r->assertThat(r.rank()).isNotNull());
        var owner=user(false);var draft=suites.create(owner,new SuiteService.SuiteInput("draft-"+id(),"1.0.0","Private fixture",List.of(new SuiteService.Member(v,1)),3));
        mvc.perform(get("/api/v1/rankings/live").param("scope","SUITE").param("scopeId",draft.id())).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/rankings/live").param("scope","SUITE")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/rankings/live").param("metric","RULE_SCORE").param("source","ANONYMOUS")).andExpect(status().isBadRequest());
    }
    @Test void sourceAndTrackFiltersDoNotMixAndPrivatePendingModelsRemainPrivate()throws Exception{
        String v=version("FRONTEND",true);votes(v,minimal(v,"Community A"),minimal(v,"Community B"),"LEFT");
        assertThat(live.board(GLOBAL,null,COMMUNITY,PREFERENCE,PreferenceRankingService.Source.COMMUNITY).entries()).hasSize(2);
        assertThat(live.board(GLOBAL,null,COMMUNITY,PREFERENCE,ANONYMOUS).entries()).isEmpty();
        assertThat(live.board(GLOBAL,null,PLATFORM,PREFERENCE,ALL).entries()).isEmpty();
        String s=minimal(v,"Private pending fixture");String model=models.forSubmission(s).id();db.jdbc.update("update submissions set status='DRAFT' where id=?",s);
        mvc.perform(get("/api/v1/model-identities/"+model+"/live-ranking")).andExpect(status().isNotFound());
        db.jdbc.update("update benchmarks set active=false where id=?",family(v));assertThat(board().entries()).isEmpty();
    }
    @Test void optionalReasoningEffortSplitsRuleConfigurationButKeepsOnePreferenceModel(){
        String v=version("FRONTEND",true);String a=artifact(user(false),v,complete("Effort A"),null,true),b=artifact(v,"Effort B",null);
        var high=new RunConfig("Effort A","fixture","Agent","v1",1,false,false,10L,100L,"Synthetic fixture","high");
        String highArtifact=artifact(user(false),v,high,null,true);for(int n=0;n<3;n++){var voter=user(false);vote(voter,v,a,b,"LEFT",true);vote(voter,v,highArtifact,b,"LEFT",true);}
        assertThat(board().entries()).hasSize(2);assertThat(row(board(),"Effort A").configuration()).isNull();
        assertThat(live.board(GLOBAL,null,COMMUNITY,RULE_SCORE,ALL).entries()).filteredOn(r->r.model().equals("Effort A")).hasSize(2);
    }
    @Test void controlledFailuresCountActualAttemptsAndNeverHumanParticipants(){
        var admin=user(true);String v=version("BACKEND",false),suite=suite(3,new SuiteService.Member(v,1));
        var model=suites.model(admin,new SuiteService.ModelInput("fixture","controlled-model","Controlled fixture","v1"));
        var harness=suites.harness(admin,new SuiteService.HarnessInput("Fixture harness","v1",32,1000));
        for(int n=0;n<4;n++){String run=id();db.jdbc.update("insert into controlled_runs(id,owner_id,suite_id,model_id,harness_id,status,idempotency_key,request_hash,created_at,finished_at) values (?,?,?,?,?,'FAILED',?,?,?,?)",run,admin.id(),suite,model.id(),harness.id(),run,Json.hash(run),now(),now());db.jdbc.update("insert into controlled_run_items(id,run_id,version_id,status,started_at,finished_at) values (?,?,?,'FAILED',?,?)",id(),run,v,n<3?now():null,now());}
        var result=live.board(GLOBAL,null,PLATFORM,RULE_SCORE,ALL);assertThat(result.entries()).hasSize(1);var entry=result.entries().getFirst();
        assertThat(entry.score()).isZero();assertThat(entry.startedAttempts()).isEqualTo(3);assertThat(entry.participants()).isZero();
        assertThat(entry.observedScore()).isZero();assertThat(entry.scoreAdjustment().participants()).isZero();
        assertThat(entry.scoreAdjustment().independentSamples()).isEqualTo(3);assertThat(entry.scoreAdjustment().sampleUnit()).isEqualTo("STARTED_ATTEMPTS");
        assertThat(entry.parts().getFirst().samples()).isEqualTo(3);assertThat(entry.parts().getFirst().sampleUnit()).isEqualTo("STARTED_ATTEMPTS");
    }
    @Test void moderationApiEnforcesRolesRequiredBooleanAndReasonAndKeepsNotesPrivate()throws Exception{
        String v=version("FRONTEND",true);votes(v,minimal(v,"API A"),minimal(v,"API B"),"LEFT");
        var session=auth.register("live_api_"+id().replace("-",""),"abcdef","Synthetic API user");entityManager.flush();
        String url="/api/v1/admin/rankings/live/exclusions/"+family(v),bearer="Bearer "+session.accessToken();
        mvc.perform(put(url).header("Authorization",bearer).contentType("application/json").content(json.write(Map.of("excluded",true,"reason","Private fixture note")))).andExpect(status().isForbidden());
        db.jdbc.update("update user_accounts set role='ADMIN' where id=?",session.user().id());entityManager.clear();
        for(var body:List.of(Map.of("reason","Missing boolean"),Map.of("excluded",true,"reason","   "),Map.of("excluded",true,"reason","x".repeat(2001))))
            mvc.perform(put(url).header("Authorization",bearer).contentType("application/json").content(json.write(body))).andExpect(status().isBadRequest());
        mvc.perform(put(url).header("Authorization",bearer).contentType("application/json").content(json.write(Map.of("excluded",true,"reason","Private fixture note")))).andExpect(status().isOk());
        mvc.perform(get("/api/v1/admin/rankings/live/pool").header("Authorization",bearer)).andExpect(status().isOk()).andExpect(jsonPath("$[0].moderationReason").value("Private fixture note"));
        var publicBody=mvc.perform(get("/api/v1/rankings/live")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(publicBody).doesNotContain("Private fixture note");
        mvc.perform(put(url).header("Authorization",bearer).contentType("application/json").content(json.write(Map.of("excluded",false,"reason","Restored fixture")))).andExpect(status().isOk());
        assertThat(board().entries()).hasSize(2);
    }
    @Test void canonicalMergeAndUndoImmediatelyRegroupSavedVotesWithoutRewritingDeclarations(){
        String v=version("FRONTEND",true),a=artifact(v,"Canonical A",null),b=artifact(v,"Canonical B",null),alternate=minimal(v,"Alternate A");
        var voters=votes(v,a,b,"LEFT");for(var voter:voters)vote(voter,v,alternate,b,"LEFT",false);
        var admin=user(true);String from=models.forSubmission(alternate).id(),to=models.forSubmission(a).id();
        String declared=str(db.one("select run_config_json from submissions where id=?",alternate),"run_config_json");
        assertThat(board().entries()).hasSize(3);models.merge(admin,from,new ModelIdentityService.MergeInput(to,models.revision(),"Synthetic correction"));
        assertThat(board().entries()).hasSize(2);assertThat(row(board(),"Canonical A").participants()).isEqualTo(3);assertThat(row(board(),"Canonical A").parts().getFirst().artifacts()).isEqualTo(2);
        assertThat(str(db.one("select run_config_json from submissions where id=?",alternate),"run_config_json")).isEqualTo(declared);
        assertThat(live.model(from,COMMUNITY,PREFERENCE,ALL).entries()).hasSize(1);
        models.undoMerge(admin,from,"Synthetic undo");assertThat(board().entries()).hasSize(3);
    }
    @Test void broadStrongScoresOutrankSparsePerfectScoresButMediocreCoverageDoesNot() {
        String sparse=version("FRONTEND",false);for(int n=0;n<3;n++)artifact(sparse,"Sparse perfect",100.0);
        var contributors=new ArrayList<Actor>();for(int n=0;n<12;n++)contributors.add(user(false));
        for(int b=0;b<5;b++){String v=version("FRONTEND",false);for(int n=0;n<3;n++){
            var contributor=contributors.get((b*3+n)%12);
            artifact(contributor,v,complete("Broad strong"),95.0,true);
            artifact(contributor,v,complete("Broad mediocre"),60.0,true);
        }}
        var result=live.board(GLOBAL,null,COMMUNITY,RULE_SCORE,ALL);
        var strong=row(result,"Broad strong");var solo=row(result,"Sparse perfect");var mediocre=row(result,"Broad mediocre");
        assertThat(strong.rank()).isEqualTo(1);assertThat(solo.rank()).isEqualTo(2);assertThat(mediocre.rank()).isEqualTo(3);
        assertThat(strong.score()).isCloseTo(83.9616690486,within(1e-8));assertThat(solo.score()).isCloseTo(76.3397459622,within(1e-8));
        assertThat(strong.observedScore()).isEqualTo(95);assertThat(strong.scoreAdjustment().independentSamples()).isEqualTo(12);
        assertThat(strong.coveredDomains()).isEqualTo(1);assertThat(strong.domains()).filteredOn(d->!d.category().equals("FRONTEND")).allSatisfy(d->assertThat(d.score()).isNull());
    }
    @Test void preferenceEvidenceUsesOnlyQualifiedTasksAndNeverRewardsRepeatedUploads() {
        String v=version("FRONTEND",true),a=minimal(v,"Evidence A"),b=minimal(v,"Evidence B");
        var voters=votes(v,a,b,"LEFT");var before=row(board(),"Evidence A");
        for(var voter:voters)vote(voter,v,minimal(v,"Evidence A"),b,"LEFT",false);
        var duplicate=row(board(),"Evidence A");assertThat(duplicate.score()).isEqualTo(before.score());
        String shortTask=version("FRONTEND",true),shortA=minimal(shortTask,"Evidence A"),shortB=minimal(shortTask,"Short B"),shortC=minimal(shortTask,"Short C");
        vote(user(false),shortTask,shortA,shortB,"LEFT",false);vote(user(false),shortTask,shortA,shortB,"LEFT",false);
        votes(shortTask,shortB,shortC,"LEFT");var withShort=row(board(),"Evidence A");
        assertThat(withShort.participants()).isEqualTo(5);assertThat(withShort.scoreAdjustment().participants()).isEqualTo(3);
        assertThat(withShort.scoreAdjustment().benchmarkFamilies()).isEqualTo(1);assertThat(withShort.score()).isEqualTo(before.score());
        assertThat(withShort.parts()).filteredOn(p->p.versionId().equals(shortTask)).allSatisfy(p->assertThat(p.status()).isEqualTo("INSUFFICIENT_SAMPLES"));
        String second=version("FRONTEND",true);votes(second,minimal(second,"Evidence A"),minimal(second,"Second B"),"LEFT");
        var broader=row(board(),"Evidence A");assertThat(broader.score()).isGreaterThan(before.score());
        var admin=user(true);live.exclude(admin,family(second),new LiveRankingService.ExclusionInput(true,"Synthetic exclusion"));
        assertThat(row(board(),"Evidence A").score()).isEqualTo(before.score());
        live.exclude(admin,family(second),new LiveRankingService.ExclusionInput(false,"Synthetic restoration"));
        assertThat(row(board(),"Evidence A").score()).isEqualTo(broader.score());
        String fixed=suite(3,new SuiteService.Member(v,1));var unchanged=row(live.board(SUITE,fixed,COMMUNITY,PREFERENCE,ALL),"Evidence A");
        assertThat(unchanged.score()).isEqualTo(100);assertThat(unchanged.scoreAdjustment().applied()).isFalse();
    }
}
