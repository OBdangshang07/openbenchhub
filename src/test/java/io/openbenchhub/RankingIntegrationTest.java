package io.openbenchhub;

import io.openbenchhub.auth.Actor;
import io.openbenchhub.benchmark.*;
import io.openbenchhub.common.*;
import io.openbenchhub.controlled.SuiteService;
import io.openbenchhub.ranking.RankingService;
import io.openbenchhub.ranking.RankingDiagnosticsService;
import io.openbenchhub.submission.RunConfig;
import java.math.BigDecimal;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import static io.openbenchhub.common.Db.*;
import static io.openbenchhub.ranking.RankingService.Track.*;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Synthetic data stays inside the isolated MySQL test database and rolls back per test. */
@SpringBootTest @AutoConfigureMockMvc @ActiveProfiles("test") @Transactional
class RankingIntegrationTest {
    @Autowired Db db; @Autowired Json json; @Autowired RankingService ranks; @Autowired SuiteService suites; @Autowired MockMvc mvc;
    @Autowired io.openbenchhub.review.ReviewService reviews;
    @Autowired io.openbenchhub.model.ModelIdentityService models;
    @Autowired RankingDiagnosticsService diagnostics;
    @Test void diagnosticsShowLiveBlockersWithoutPromotingPreferencesOrRewritingBatches()throws Exception {
        db.jdbc.update("delete from ranking_pool");var admin=user(true);var owner=user(false);var voter=user(false);
        String rubric=version(owner,"FRONTEND",false),pair=version(owner,"MATH",true);
        var minimal=new RunConfig("diagnostic-a",null,null,null,null,null,null,null,null,null);
        String a=artifact(owner,rubric,minimal,null),b=artifact(owner,rubric,new RunConfig("diagnostic-b",null,null,null,null,null,null,null,null,null),null);
        db.jdbc.update("update model_identities m join submission_model_assignments a on a.model_identity_id=m.id set m.status='PENDING' where a.submission_id in (?,?)",a,b);
        String c=artifact(owner,pair,"diagnostic-c",null),d=artifact(owner,pair,"diagnostic-d",null);
        ranks.admit(admin,rubric,new RankingService.PoolInput("diag-rubric","Synthetic fixture"));
        ranks.admit(admin,pair,new RankingService.PoolInput("diag-pair","Synthetic fixture"));
        var batch=ranks.publish(admin,new RankingService.PublishInput("Synthetic diagnostics",3));
        String frozen=db.jdbc.queryForObject("select community_json from ranking_snapshots where id=?",String.class,batch.id());
        vote(voter,rubric,a,b,"LEFT");db.jdbc.update("update blind_pairs set ranking_eligible=false where version_id=?",rubric);
        vote(voter,pair,c,d,"TIE");
        var result=diagnostics.global(COMMUNITY,batch.id());
        assertThat(result.artifacts()).isEqualTo(4);assertThat(result.preferenceVotes()).isEqualTo(2);
        assertThat(result.preferenceParticipants()).isEqualTo(1); // Same voter across tasks is counted once.
        assertThat(result.publishedRankedModels()).isZero();
        assertThat(result.missingDomains()).containsExactlyInAnyOrder("BACKEND","ALGORITHM","RESEARCH","WRITING");
        var task=result.members().stream().filter(m->m.member().versionId().equals(rubric)).findFirst().orElseThrow();
        assertThat(task.incompleteDeclarations()).isEqualTo(2);assertThat(task.unconfirmedArtifacts()).isEqualTo(2);
        assertThat(task.scoredArtifacts()).isZero();assertThat(task.eligibleVotes()).isZero();
        assertThat(task.issues()).contains("MISSING_RULE_SCORES","INCOMPLETE_DECLARATIONS","UNCONFIRMED_MODELS");
        assertThat(result.members().stream().filter(m->m.member().versionId().equals(pair)).findFirst().orElseThrow().eligibleVotes()).isEqualTo(1);
        mvc.perform(get("/api/v1/rankings/global/diagnostics").param("snapshotId",batch.id())).andExpect(status().isOk()).andExpect(jsonPath("$.preferenceVotes").value(2));
        assertThat(db.jdbc.queryForObject("select community_json from ranking_snapshots where id=?",String.class,batch.id())).isEqualTo(frozen);
        db.jdbc.update("update submissions set status='HIDDEN' where id=?",a);
        assertThat(diagnostics.global(COMMUNITY,batch.id()).preferenceVotes()).isEqualTo(1);
        db.jdbc.update("update benchmark_versions set status='WITHDRAWN' where id=?",pair);
        assertThat(diagnostics.global(COMMUNITY,batch.id()).members()).extracting(m->m.member().versionId()).doesNotContain(pair);
    }
    @Test void disabledVotersLeaveLiveScoresAndInvalidateFrozenVoteEvidenceWithoutRewritingSnapshots() {
        db.jdbc.update("delete from ranking_pool");var admin=user(true);var owner=user(false);var voter=user(false);
        String v=version(owner,"FRONTEND",true),a=artifact(owner,v,"disabled-voter-a",null),b=artifact(owner,v,"disabled-voter-b",null);
        vote(voter,v,a,b,"LEFT");
        assertThat(ranks.version(v,COMMUNITY).entries()).allSatisfy(r->assertThat(r.parts().getFirst().samples()).isEqualTo(1));
        ranks.admit(admin,v,new RankingService.PoolInput("disabled-voter-fixture","Synthetic admission"));
        var batch=ranks.publish(admin,new RankingService.PublishInput("Synthetic disabled voter snapshot",3));
        String frozen=db.jdbc.queryForObject("select community_json from ranking_snapshots where id=?",String.class,batch.id());
        db.jdbc.update("update user_accounts set disabled=true where id=?",voter.id());
        assertThat(ranks.version(v,COMMUNITY).entries()).allSatisfy(r->assertThat(r.parts().getFirst().samples()).isZero());
        assertThat(diagnostics.global(COMMUNITY,batch.id()).preferenceVotes()).isZero();
        assertThat(ranks.global(COMMUNITY,batch.id()).snapshot().valid()).isFalse();
        assertThat(db.jdbc.queryForObject("select community_json from ranking_snapshots where id=?",String.class,batch.id())).isEqualTo(frozen);
        db.jdbc.update("update user_accounts set disabled=false where id=?",voter.id());
        assertThat(ranks.global(COMMUNITY,batch.id()).snapshot().valid()).isTrue();
    }

    @Test void independentVoteExclusionSurvivesAccountReenableAndKeepsSealedVotes(){
        db.jdbc.update("delete from ranking_pool");var owner=user(false);var voter=user(false);
        String v=version(owner,"FRONTEND",true),a=artifact(owner,v,"excluded-a",null),b=artifact(owner,v,"excluded-b",null);
        vote(voter,v,a,b,"LEFT");String before=db.jdbc.queryForObject("select choice from blind_pairs where user_id=? and version_id=?",String.class,voter.id(),v);
        db.jdbc.update("update user_accounts set votes_excluded=true,disabled=false where id=?",voter.id());
        assertThat(ranks.version(v,COMMUNITY).entries()).allSatisfy(r->assertThat(r.parts().getFirst().samples()).isZero());
        assertThat(reviews.statistics(v).completedVotes()).isZero();
        assertThat(db.jdbc.queryForObject("select choice from blind_pairs where user_id=? and version_id=?",String.class,voter.id(),v)).isEqualTo(before);
        db.jdbc.update("update user_accounts set votes_excluded=false where id=?",voter.id());
        assertThat(reviews.statistics(v).completedVotes()).isEqualTo(1);
    }

    @Test void platformPairingSeparatesSourcesAndAllowsSharedOperator(){var operator=user(true);String v=version(operator,"FRONTEND",true);String a=artifact(operator,v,"model-a",null),b=artifact(operator,v,"model-b",null);db.jdbc.update("update submissions set provenance='PLATFORM_CONTROLLED',leaderboard_eligibility='SUITE_CANDIDATE' where id in (?,?)",a,b);artifact(user(false),v,"community-model",null);var pair=reviews.issue(user(false),v);assertThat(pair.rankingEligible()).isTrue();var row=db.one("select * from blind_pairs where id=?",pair.id());assertThat(Set.of(str(row,"left_id"),str(row,"right_id"))).containsExactlyInAnyOrder(a,b);}
    private Actor user(boolean admin){String id=id();db.jdbc.update("insert into user_accounts(id,created_at,login,password_hash,role,disabled,display_name) values (?,?,?,?,?,false,'测试用户')",id,now(),"rank-"+id,"unused-fixture",admin?"ADMIN":"USER");return new Actor(id,"fixture",admin?"ADMIN":"USER");}
    private String version(Actor owner,String category,boolean pair){
        String family=id(),v=id();var spec=new BenchmarkSpec("排名集成测试 — 合成数据","Never a real model score",BenchmarkSpec.Category.valueOf(category),BenchmarkSpec.Kind.HOSTED,"Fixture task","CC0-1.0","test",null,null,List.of("test-fixture"),List.of(),new BenchmarkSpec.Output(BenchmarkSpec.OutputKind.TEXT,List.of()),new BenchmarkSpec.Permissions(false,false,false,List.of()),new BenchmarkSpec.Limits(100,1,1000),new BenchmarkSpec.EvaluationRule(pair?BenchmarkSpec.EvaluationMode.HUMAN_PAIRWISE:BenchmarkSpec.EvaluationMode.HUMAN_RUBRIC,pair?List.of():List.of(new BenchmarkSpec.Criterion("quality","质量","Fixture criterion",new BigDecimal("100"))),"Fixture rules"));
        db.jdbc.update("insert into benchmarks values (?,?,?,?,true)",family,now(),owner.id(),"rank-"+family);
        db.jdbc.update("insert into benchmark_versions(id,created_at,benchmark_id,number,status,title,category,kind,spec_json,manifest_hash,review_note,published_at,revision) values (?,?,?,'1.0.0','PUBLISHED',?,?,'HOSTED',?,?, '',?,0)",v,now(),family,spec.title(),category,json.write(spec),Json.hash(v),now());return v;
    }
    private String artifact(Actor owner,String v,String model,Double score){return artifact(owner,v,new RunConfig(model,"Fixture","Agent","v1",1,false,false,10,100,"Synthetic test"),score);}
    private String artifact(Actor owner,String v,RunConfig run,Double score){String id=id();db.jdbc.update("insert into submissions(id,created_at,version_id,owner_id,status,idempotency_key,request_hash,content_hash,run_config_json,provenance,leaderboard_eligibility,text_content,sealed_at,moderation_note,revision) values (?,?,?,?,'SEALED',?,?,?,?,'SELF_REPORTED','COMMUNITY_ONLY','Fixture',?,'',0)",id,now(),v,owner.id(),id,Json.hash(id),Json.hash(id),json.write(run),now());
        db.jdbc.update("update submissions set text_content=? where id=?","Synthetic artifact "+id,id);
        var resolved=models.resolve(run.model(),run.provider(),null);if(resolved.model()==null)models.create(user(true),new io.openbenchhub.model.ModelIdentityService.Input(run.model().strip().toLowerCase(Locale.ROOT),"Fixture","v1","","Synthetic test fixture",null,"CONFIRMED","Fixture"));models.assign(owner,id,run.model(),run.provider(),null);
        if(score!=null)evaluation(id,v,score,null);return id;}
    private String evaluation(String submission,String version,Double score,String prior){String id=id();db.jdbc.update("insert into evaluations(id,created_at,submission_id,version_id,evaluator_id,method,rubric_hash,status,score,details_json,supersedes_id,review_round) values (?,?,?,?,?,'HUMAN_RUBRIC_V1',?,?,?,'{}',?,?)",id,now(),submission,version,"fixture-reviewer",Json.hash(version),score==null?"UNVERIFIABLE":"COMPLETED",score,prior,prior==null?0:1);return id;}
    private SuiteService.SuiteInput definition(String slug,String version,List<SuiteService.Member> members){return new SuiteService.SuiteInput(slug,version,"合成测试基准集",members,3);}
    private SuiteService.SuiteView suite(Actor owner,Actor admin,String... versions){var s=suites.create(owner,definition("rank-"+id(),"1.0.0",Arrays.stream(versions).map(v->new SuiteService.Member(v,1)).toList()));suites.requestReview(owner,s.id());return suites.review(admin,s.id(),new SuiteService.SuiteReview(true,"Fixture approval"));}
    private void vote(Actor voter,String v,String left,String right,String choice){db.jdbc.update("insert into blind_pairs(id,created_at,user_id,version_id,left_id,right_id,pair_key,expires_at,choice,voted_at,revision) values (?,?,?,?,?,?,?,?,?,?,0)",id(),now(),voter.id(),v,left,right,left+":"+right,now(),choice,now());}

    @Test void uploaderVoteCountsOnceAsPreferenceButNotIndependentRankingEvidence() {
        var owner=user(false);String v=version(owner,"FRONTEND",true);
        artifact(owner,v,"self-voter-a",null);artifact(user(false),v,"self-voter-b",null);
        var pair=reviews.issue(owner,v,io.openbenchhub.review.ReviewService.ComparisonMode.COMMUNITY);assertThat(pair.rankingEligible()).isFalse();
        reviews.vote(owner,pair.id(),io.openbenchhub.review.ReviewService.Choice.LEFT);
        reviews.vote(owner,pair.id(),io.openbenchhub.review.ReviewService.Choice.LEFT);
        assertThat(reviews.statistics(v).completedVotes()).isEqualTo(1);
        assertThat(ranks.version(v,COMMUNITY).entries()).allSatisfy(r->assertThat(r.parts().getFirst().samples()).isZero());
        var independent=reviews.issue(user(false),v);assertThat(independent.rankingEligible()).isTrue();
    }
    @Test void communityPreferenceVotesCannotPromoteModelsEvenWithCompleteDeclarations() {
        var owner=user(false);String v=version(owner,"FRONTEND",true);
        String a=artifact(owner,v,"preference-a",null),b=artifact(owner,v,"preference-b",null);
        for(int n=0;n<3;n++){var voter=user(false);var pair=reviews.issue(voter,v);assertThat(pair.rankingEligible()).isFalse();reviews.vote(voter,pair.id(),io.openbenchhub.review.ReviewService.Choice.LEFT);}
        assertThat(reviews.statistics(v).completedVotes()).isEqualTo(3);
        assertThat(ranks.version(v,COMMUNITY).entries()).hasSize(2).allSatisfy(r->{assertThat(r.rank()).isNull();assertThat(r.parts().getFirst().samples()).isZero();});
    }
    @Test void communityWeightsContributorsInsteadOfUploadsAndExcludesInvalidConditions() throws Exception {
        var owner=user(false);String v=version(owner,"MATH",false);for(int n=0;n<10;n++)artifact(owner,v," MODEL  V1 ",100.0);artifact(user(false),v,"model v1",0.0);artifact(user(false),v,"model v1",50.0);
        artifact(owner,v,new RunConfig("excluded","Fixture","Agent","v1",1,true,false,10,100,""),100.0);
        artifact(owner,v,new RunConfig("over-budget","Fixture","Agent","v1",2,false,false,10,100,""),100.0);
        var board=ranks.version(v,COMMUNITY);assertThat(board.entries()).hasSize(1);var row=board.entries().getFirst();assertThat(row.score()).isEqualTo(50);assertThat(row.rank()).isEqualTo(1);assertThat(row.parts().getFirst().samples()).isEqualTo(3);assertThat(row.parts().getFirst().artifacts()).isEqualTo(12);
        assertThat(ranks.version(v,PLATFORM).entries()).isEmpty();
        mvc.perform(get("/api/v1/rankings/versions/"+v)).andExpect(status().isOk());mvc.perform(get("/api/v1/admin/rankings/pool")).andExpect(status().isUnauthorized());
    }
    @Test void collectionRequiresEveryMemberAndUsesPublishedWeights(){var admin=user(true);var owner=user(false);String a=version(owner,"MATH",false),b=version(owner,"ALGORITHM",false);var s=suites.create(owner,definition("rank-"+id(),"1.0.0",List.of(new SuiteService.Member(a,1),new SuiteService.Member(b,3))));suites.publish(admin,s.id());
        for(int n=0;n<3;n++)artifact(user(false),a,"model",100.0);var partial=ranks.suite(s.id(),COMMUNITY).entries().getFirst();assertThat(partial.score()).isNull();assertThat(partial.coverage()).isEqualTo(.5);assertThat(partial.parts().get(1).status()).isEqualTo("MISSING");
        for(int n=0;n<3;n++)artifact(user(false),b,"model",0.0);assertThat(ranks.suite(s.id(),COMMUNITY).entries().getFirst().score()).isEqualTo(25);
    }
    @Test void collectionsHaveOwnerReviewFreezeAndSeparateVersionHistory(){var owner=user(false);var outsider=user(false);var admin=user(true);String v=version(owner,"WRITING",false);var def=definition("rank-"+id(),"1.0.0",List.of(new SuiteService.Member(v,1)));var s=suites.create(owner,def);
        assertThatThrownBy(()->suites.detail(s.id(),outsider)).isInstanceOf(ApiException.class);assertThatThrownBy(()->suites.update(outsider,s.id(),new SuiteService.SuiteUpdate(def,0))).isInstanceOf(ApiException.class);
        suites.requestReview(owner,s.id());suites.review(admin,s.id(),new SuiteService.SuiteReview(false,"Private reviewer note"));var rejected=suites.detail(s.id(),owner);assertThat(rejected.status()).isEqualTo("REJECTED");
        var edited=suites.update(owner,s.id(),new SuiteService.SuiteUpdate(def,rejected.revision()));assertThat(edited.status()).isEqualTo("DRAFT");suites.requestReview(owner,s.id());var frozen=suites.review(admin,s.id(),new SuiteService.SuiteReview(true,"private approval"));assertThat(suites.detail(s.id(),null).reviewNote()).isNull();
        assertThatThrownBy(()->suites.update(owner,s.id(),new SuiteService.SuiteUpdate(def,frozen.revision()))).isInstanceOf(ApiException.class);
        suites.create(owner,definition(def.slug(),"2.0.0",def.members()));assertThat(suites.history(s.id(),null)).hasSize(1);assertThat(suites.history(s.id(),owner)).hasSize(2);
        assertThatThrownBy(()->suites.create(outsider,definition(def.slug(),"3.0.0",def.members()))).isInstanceOf(ApiException.class);
        assertThatThrownBy(()->suites.create(owner,definition("rank-"+id(),"1.0.0",List.of(new SuiteService.Member(v,1),new SuiteService.Member(v,2))))).isInstanceOf(ApiException.class);
    }
    @Test void pairwiseCountsIndependentVotersAndDisconnectedGraphsStayCandidates(){var owner=user(false);String v=version(owner,"FRONTEND",true);var a=artifact(owner,v,"a",null);var b=artifact(user(false),v,"b",null);var voter=user(false);
        vote(voter,v,a,b,"LEFT");for(int n=0;n<4;n++)vote(voter,v,artifact(owner,v,"a",null),artifact(user(false),v,"b",null),"LEFT");
        assertThat(ranks.version(v,COMMUNITY).entries()).allSatisfy(r->{assertThat(r.rank()).isNull();assertThat(r.parts().getFirst().samples()).isEqualTo(1);});
        vote(user(false),v,a,b,"LEFT");vote(user(false),v,a,b,"TIE");var connected=ranks.version(v,COMMUNITY);assertThat(connected.entries().getFirst().identity().model()).isEqualTo("a");assertThat(connected.entries().getFirst().rank()).isEqualTo(1);
        var c=artifact(user(false),v,"c",null);var d=artifact(user(false),v,"d",null);for(int n=0;n<3;n++)vote(user(false),v,c,d,"LEFT");assertThat(ranks.version(v,COMMUNITY).entries()).allSatisfy(r->{assertThat(r.rank()).isNull();assertThat(r.parts().getFirst().status()).isEqualTo("DISCONNECTED");});
    }
    @Test void globalWeightsDomainsNotBenchmarkCountAndFreezesResults(){db.jdbc.update("delete from ranking_pool");var admin=user(true);var owner=user(false);var ids=new ArrayList<String>();
        for(var category:BenchmarkSpec.Category.values()){String v=version(owner,category.name(),false);ids.add(v);ranks.admit(admin,v,new RankingService.PoolInput("fixture-"+v,"Synthetic pool"));for(int n=0;n<3;n++)artifact(user(false),v,"model",category==BenchmarkSpec.Category.MATH?100.0:0.0);}
        String extra=version(owner,"MATH",false);ranks.admit(admin,extra,new RankingService.PoolInput("fixture-"+extra,"Synthetic pool"));for(int n=0;n<3;n++)artifact(user(false),extra,"model",100.0);
        assertThat(ranks.preview(admin,3).community().entries().getFirst().score()).isCloseTo(100.0/BenchmarkSpec.Category.values().length,within(1e-9));
        var snapshot=ranks.publish(admin,new RankingService.PublishInput("Synthetic snapshot",3));var original=ranks.global(COMMUNITY,snapshot.id()).board();artifact(user(false),ids.getFirst(),"model",100.0);assertThat(ranks.global(COMMUNITY,snapshot.id()).board()).isEqualTo(original);
        String chosen=ids.getFirst();db.jdbc.update("update submissions set status='HIDDEN' where version_id=? and owner_id<>?",chosen,owner.id());assertThat(ranks.global(COMMUNITY,snapshot.id()).snapshot().valid()).isFalse();assertThat(ranks.global(COMMUNITY,snapshot.id()).board().entries()).isEmpty();
    }
    @Test void poolRejectsDuplicateRepresentativesAndIncompleteDomainsCannotRank(){db.jdbc.update("delete from ranking_pool");var admin=user(true);String a=version(admin,"MATH",false),b=version(admin,"MATH",false);ranks.admit(admin,a,new RankingService.PoolInput("same-task","Representative"));assertThatThrownBy(()->ranks.admit(admin,b,new RankingService.PoolInput("same-task","Duplicate"))).isInstanceOf(ApiException.class);
        for(int n=0;n<3;n++)artifact(user(false),a,"model",100.0);assertThat(ranks.preview(admin,3).community().entries().getFirst().score()).isNull();var snap=ranks.publish(admin,new RankingService.PublishInput("Candidate batch",3));assertThat(ranks.global(COMMUNITY,snap.id()).board().entries().getFirst().rank()).isNull();
    }
    @Test void withdrawnBenchmarkInvalidatesBothTracksAndLeavesSnapshotMetadata(){db.jdbc.update("delete from ranking_pool");var admin=user(true);String v=version(admin,"RESEARCH",false);ranks.admit(admin,v,new RankingService.PoolInput("fixture-"+v,"Fixture"));var snapshot=ranks.publish(admin,new RankingService.PublishInput("Withdrawal test",3));db.jdbc.update("update benchmark_versions set status='WITHDRAWN' where id=?",v);for(var track:List.of(COMMUNITY,PLATFORM)){var historical=ranks.global(track,snapshot.id());assertThat(historical.snapshot().id()).isEqualTo(snapshot.id());assertThat(historical.board().valid()).isFalse();assertThat(historical.board().entries()).isEmpty();}assertThat(ranks.preview(admin,3).community().members()).isEmpty();}
    @Test void anotherVersionOfSameBenchmarkCannotMultiplyCollectionOrGlobalWeight(){db.jdbc.update("delete from ranking_pool");var admin=user(true);String v=version(admin,"MATH",false),next=id();db.jdbc.update("insert into benchmark_versions(id,created_at,benchmark_id,number,status,title,category,kind,spec_json,manifest_hash,review_note,published_at,revision) select ?,created_at,benchmark_id,'2.0.0',status,title,category,kind,spec_json,manifest_hash,review_note,published_at,revision from benchmark_versions where id=?",next,v);ranks.admit(admin,v,new RankingService.PoolInput("same-family","First"));ranks.admit(admin,next,new RankingService.PoolInput("same-family","New fixed version"));assertThat(ranks.pool(admin)).hasSize(1);assertThat(ranks.pool(admin).getFirst().versionId()).isEqualTo(next);assertThatThrownBy(()->suite(admin,admin,v,next)).isInstanceOf(ApiException.class);}
    @Test void correctedEvaluationInvalidatesSnapshotAndLiveBoardUsesOnlyCurrentReview(){db.jdbc.update("delete from ranking_pool");var admin=user(true);String v=version(admin,"WRITING",false);String submission=artifact(user(false),v,"model",100.0);ranks.admit(admin,v,new RankingService.PoolInput("fixture-"+v,"Fixture"));var snapshot=ranks.publish(admin,new RankingService.PublishInput("Review test",3));String prior=db.jdbc.queryForObject("select id from evaluations where submission_id=?",String.class,submission);evaluation(submission,v,20.0,prior);
        assertThat(ranks.version(v,COMMUNITY).entries().getFirst().parts().getFirst().score()).isEqualTo(20);assertThat(ranks.global(COMMUNITY,snapshot.id()).snapshot().valid()).isFalse();
    }
    @Test void platformCountsStartedFailuresButNotQueuedOrPendingGrades(){var admin=user(true);String v=version(admin,"BACKEND",false);var suite=suite(admin,admin,v);var model=suites.model(admin,new SuiteService.ModelInput("fixture","model","Fixture model",id()));var harness=suites.harness(admin,new SuiteService.HarnessInput("Fixture harness",id(),32,1000));
        platformItem(admin,suite.id(),v,model.id(),harness.id(),"FAILED",true,null);platformItem(admin,suite.id(),v,model.id(),harness.id(),"CANCELLED",true,null);platformItem(admin,suite.id(),v,model.id(),harness.id(),"CANCELLED",false,null);
        String submission=artifact(admin,v,"fake declaration",90.0);db.jdbc.update("update submissions set provenance='PLATFORM_CONTROLLED',leaderboard_eligibility='SUITE_CANDIDATE' where id=?",submission);platformItem(admin,suite.id(),v,model.id(),harness.id(),"COMPLETED",true,submission);
        String pending=artifact(admin,v,"fake declaration",null);db.jdbc.update("update submissions set provenance='PLATFORM_CONTROLLED',leaderboard_eligibility='SUITE_CANDIDATE' where id=?",pending);platformItem(admin,suite.id(),v,model.id(),harness.id(),"COMPLETED",true,pending);
        var row=ranks.version(v,PLATFORM).entries().getFirst();assertThat(row.score()).isEqualTo(30);assertThat(row.parts().getFirst().samples()).isEqualTo(3);assertThat(row.parts().getFirst().pending()).isEqualTo(1);assertThat(row.identity().model()).startsWith("Fixture model");assertThat(ranks.version(v,COMMUNITY).entries()).isEmpty();
    }
    private void platformItem(Actor admin,String suite,String v,String model,String harness,String status,boolean started,String submission){String run=id();db.jdbc.update("insert into controlled_runs(id,owner_id,suite_id,model_id,harness_id,status,idempotency_key,request_hash,created_at,finished_at) values (?,?,?,?,?,'COMPLETED',?,?,?,?)",run,admin.id(),suite,model,harness,run,Json.hash(run),now(),now());db.jdbc.update("insert into controlled_run_items(id,run_id,version_id,status,submission_id,started_at,finished_at) values (?,?,?,?,?,?,?)",id(),run,v,status,submission,started?now():null,now());}
    @Test void catalogCorrectionInvalidatesSnapshotEvenWhenAllStartedRunsFailedWithoutArtifacts(){db.jdbc.update("delete from ranking_pool");var admin=user(true);String v=version(admin,"BACKEND",false);var suite=suite(admin,admin,v);var model=suites.model(admin,new SuiteService.ModelInput("fixture","failed-only","Failure accounting fixture",id()));var harness=suites.harness(admin,new SuiteService.HarnessInput("Failure fixture harness",id(),32,1000));for(int i=0;i<3;i++)platformItem(admin,suite.id(),v,model.id(),harness.id(),"FAILED",true,null);ranks.admit(admin,v,new RankingService.PoolInput("failed-"+v,"Fixture"));var snapshot=ranks.publish(admin,new RankingService.PublishInput("Synthetic failed attempts",3));assertThat(ranks.global(PLATFORM,snapshot.id()).board().entries().getFirst().parts().getFirst().score()).isZero();var target=models.create(admin,new io.openbenchhub.model.ModelIdentityService.Input("Correct failure attribution","Fixture","v1","","Synthetic fixture",null,"CONFIRMED","Fixture"));models.linkCatalog(admin,model.id(),new io.openbenchhub.model.ModelIdentityService.AssignmentInput(target.id(),"Fixture attribution correction"));assertThat(ranks.global(PLATFORM,snapshot.id()).snapshot().valid()).isFalse();}
}
