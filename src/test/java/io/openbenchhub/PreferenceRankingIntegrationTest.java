package io.openbenchhub;

import io.openbenchhub.auth.Actor;
import io.openbenchhub.benchmark.*;
import io.openbenchhub.common.*;
import io.openbenchhub.model.ModelIdentityService;
import io.openbenchhub.ranking.*;
import io.openbenchhub.review.ReviewService;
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
import static io.openbenchhub.ranking.PreferenceRankingService.Source.ALL;
import static io.openbenchhub.ranking.PreferenceRankingService.Source.ANONYMOUS;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Synthetic transactional fixtures in real MySQL. No production model votes are created. */
@SpringBootTest @AutoConfigureMockMvc @ActiveProfiles("test") @Transactional
class PreferenceRankingIntegrationTest {
    @Autowired Db db; @Autowired Json json; @Autowired MockMvc mvc;
    @Autowired PreferenceRankingService preferences; @Autowired RankingService ranks;
    @Autowired ReviewService reviews; @Autowired ModelIdentityService models;

    private Actor user() {
        String id=id();db.jdbc.update("insert into user_accounts(id,created_at,login,password_hash,role,disabled,display_name) values (?,?,?,'unused-fixture','USER',false,'合成测试用户')",id,now(),"pref-"+id);
        return new Actor(id,"fixture","USER");
    }
    private String version(Actor owner) {
        String family=id(),version=id();
        var spec=new BenchmarkSpec("实时偏好 — 隔离合成测试","Not real model evidence",BenchmarkSpec.Category.WRITING,BenchmarkSpec.Kind.HOSTED,"Fixture task","CC0-1.0","test",null,null,List.of(),List.of(),new BenchmarkSpec.Output(BenchmarkSpec.OutputKind.TEXT,List.of()),new BenchmarkSpec.Permissions(false,false,false,List.of()),new BenchmarkSpec.Limits(100,1,1000),new BenchmarkSpec.EvaluationRule(BenchmarkSpec.EvaluationMode.HUMAN_RUBRIC,List.of(new BenchmarkSpec.Criterion("quality","质量","Fixture",new BigDecimal("100"))),"Fixture rules"));
        db.jdbc.update("insert into benchmarks values (?,?,?,?,true)",family,now(),owner.id(),"pref-"+family);
        db.jdbc.update("insert into benchmark_versions(id,created_at,benchmark_id,number,status,title,category,kind,spec_json,manifest_hash,review_note,published_at,revision) values (?,?,?,'1.0.0','PUBLISHED',?,'WRITING','HOSTED',?,?,'',?,0)",version,now(),family,spec.title(),json.write(spec),Json.hash(version),now());
        return version;
    }
    private String artifact(Actor owner,String version,String model) {
        String id=id();var run=new RunConfig(model,null,null,null,null,null,null,null,null,null);
        db.jdbc.update("insert into submissions(id,created_at,version_id,owner_id,status,idempotency_key,request_hash,content_hash,run_config_json,provenance,leaderboard_eligibility,text_content,sealed_at,moderation_note,revision) values (?,?,?,?,'SEALED',?,?,?,?,'SELF_REPORTED','COMMUNITY_ONLY',?,?,'',0)",id,now(),version,owner.id(),id,Json.hash(id),Json.hash(id),json.write(run),"Synthetic preference artifact "+id,now());
        models.assign(owner,id,model,null,null);return id;
    }
    private String vote(Actor voter,String version,String left,String right,String choice) {
        String id=id(),key=left.compareTo(right)<0?left+":"+right:right+":"+left;
        db.jdbc.update("insert into blind_pairs(id,created_at,user_id,version_id,left_id,right_id,pair_key,expires_at,choice,voted_at,ranking_eligible,revision) values (?,?,?,?,?,?,?,?,?,?,false,0)",id,now(),voter.id(),version,left,right,key,now(),choice,choice==null?null:now());
        return id;
    }
    private PreferenceRankingService.PreferenceBoard board(String version) {return preferences.version(version,COMMUNITY,ALL);}
    private PreferenceRankingService.PreferenceRow model(PreferenceRankingService.PreferenceBoard board,String name) {return board.entries().stream().filter(r->r.model().equals(name)).findFirst().orElseThrow();}

    @Test void firstVoteInIncompleteUnrevealedRubricRoundAppearsImmediately() throws Exception {
        var owner=user();var voter=user();String v=version(owner);
        for(int i=0;i<6;i++) artifact(owner,v,"Synthetic model "+i);
        var empty=board(v);assertThat(empty.supported()).isTrue();assertThat(empty.participants()).isZero();
        assertThat(empty.entries()).hasSize(6).allSatisfy(r->{assertThat(r.score()).isNull();assertThat(r.rank()).isNull();});
        var round=reviews.startRound(voter,v,ReviewService.ComparisonMode.ANONYMOUS);
        assertThat(round.pair().rankingEligible()).isFalse(); // rubric primary + minimal declarations
        reviews.vote(voter,round.pair().id(),ReviewService.Choice.LEFT);
        var live=board(v);assertThat(live.participants()).isEqualTo(1);assertThat(live.comparisons()).isEqualTo(1);
        assertThat(live.anonymousComparisons()).isEqualTo(1);assertThat(live.comparableComparisons()).isZero();
        assertThat(live.evaluatedModels()).isEqualTo(2);
        assertThat(live.policy()).isEqualTo("LIVE_ARTIFACT_PREFERENCE_V2");
        assertThat(live.entries().stream().mapToInt(r->r.wins()).sum()).isEqualTo(1);
        assertThat(live.entries().stream().mapToInt(r->r.losses()).sum()).isEqualTo(1);
        assertThat(live.entries().stream().filter(r->r.score()==null)).allSatisfy(r->{
            assertThat(r.winRate()).isNull();assertThat(r.opponents()).isZero();assertThat(r.effectiveComparisons()).isZero();
        });
        assertThat(live.entries().stream().filter(r->r.score()!=null)).hasSize(2).allSatisfy(r->{assertThat(r.status()).isEqualTo("SMALL_SAMPLE");assertThat(r.participants()).isEqualTo(1);assertThat(r.rank()).isNotNull();});
        assertThat(str(db.one("select status from comparison_rounds where id=?",round.id()),"status")).isEqualTo("ACTIVE");
        reviews.nextRound(voter,round.id()); // issued but never voted; simulates leaving halfway
        assertThat(board(v)).isEqualTo(live);
        reviews.revealRound(voter,round.id());assertThat(board(v)).isEqualTo(live);
        assertThat(ranks.version(v,COMMUNITY).entries()).isEmpty(); // no accidental official promotion
        var response=mvc.perform(get("/api/v1/rankings/versions/"+v+"/preferences")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(response).doesNotContain(voter.id(),owner.id(),round.id(),round.pair().id(),"left_id","right_id");
    }

    @Test void repeatedUploadsAndAliasesDoNotMultiplyOneVotersWeight() {
        var owner=user();var voter=user();String v=version(owner);
        String a=artifact(owner,v,"Deepseek-V4.1-Flash"),b=artifact(owner,v,"Synthetic other");
        vote(voter,v,a,b,"LEFT");vote(user(),v,a,b,"RIGHT");
        double before=model(board(v),"Deepseek-V4.1-Flash").score();assertThat(before).isCloseTo(50,within(1e-8));
        for(int i=0;i<5;i++) vote(voter,v,artifact(owner,v,i%2==0?"Deepseek V4.1 Flash":"Deepseekv4.1flash"),b,"LEFT");
        var board=board(v);assertThat(board.totalModels()).isEqualTo(2);assertThat(board.participants()).isEqualTo(2);assertThat(board.comparisons()).isEqualTo(7);
        var row=model(board,"Deepseek-V4.1-Flash");assertThat(row.artifacts()).isEqualTo(6);assertThat(row.participants()).isEqualTo(2);assertThat(row.score()).isCloseTo(before,within(1e-8));
        assertThat(row.wins()).isEqualTo(6);assertThat(row.losses()).isEqualTo(1);assertThat(row.ties()).isZero();
        assertThat(row.winRate()).isCloseTo(600.0/7,within(1e-8)); // observed rate differs from weighted score
        assertThat(row.effectiveComparisons()).isEqualTo(2);assertThat(row.opponents()).isEqualTo(1);
    }

    @Test void disconnectedComponentsHaveOnlyGroupRanksAndFitIndependently() {
        var owner=user();String v=version(owner);String a=artifact(owner,v,"A"),b=artifact(owner,v,"B"),c=artifact(owner,v,"C"),d=artifact(owner,v,"D");artifact(owner,v,"Unseen");
        vote(user(),v,a,b,"LEFT");var first=board(v);double score=model(first,"A").score();
        for(int i=0;i<4;i++)vote(user(),v,c,d,"RIGHT");
        var split=board(v);assertThat(split.groups()).isEqualTo(2);assertThat(split.entries()).allSatisfy(r->assertThat(r.rank()).isNull());
        assertThat(model(split,"A").score()).isCloseTo(score,within(1e-8));assertThat(model(split,"Unseen").score()).isNull();
        assertThat(model(split,"D").status()).isEqualTo("PROVISIONAL");
        vote(user(),v,b,c,"TIE");var linked=board(v);assertThat(linked.groups()).isEqualTo(1);assertThat(linked.evaluatedModels()).isEqualTo(4);
        assertThat(linked.entries().stream().filter(r->r.score()!=null)).allSatisfy(r->assertThat(r.rank()).isNotNull());
    }

    @Test void anonymousModeIsNotInferredFromComparableEligibilityAndSourcesStaySeparate() {
        var owner=user();var voter=user();String v=version(owner);artifact(owner,v,"A");artifact(owner,v,"B");
        var anonymous=reviews.startRound(voter,v,ReviewService.ComparisonMode.ANONYMOUS);reviews.vote(voter,anonymous.pair().id(),ReviewService.Choice.TIE);
        var community=reviews.startRound(owner,v,ReviewService.ComparisonMode.COMMUNITY);reviews.vote(owner,community.pair().id(),ReviewService.Choice.LEFT);
        var all=board(v);assertThat(all.participants()).isEqualTo(2);assertThat(all.anonymousParticipants()).isEqualTo(1);assertThat(all.communityParticipants()).isEqualTo(1);
        assertThat(all.comparableComparisons()).isZero();
        var anon=preferences.version(v,COMMUNITY,ANONYMOUS);assertThat(anon.comparisons()).isEqualTo(1);assertThat(anon.entries()).allSatisfy(r->{
            assertThat(r.score()).isCloseTo(50,within(1e-8));assertThat(r.winRate()).isEqualTo(50.0);
            assertThat(r.ties()).isEqualTo(1);assertThat(r.wins()).isZero();assertThat(r.losses()).isZero();
            assertThat(r.opponents()).isEqualTo(1);assertThat(r.effectiveComparisons()).isEqualTo(1);
        });
        assertThat(preferences.version(v,COMMUNITY,PreferenceRankingService.Source.COMMUNITY).comparisons()).isEqualTo(1);
        assertThat(preferences.version(v,PLATFORM,ALL).entries()).isEmpty();
    }

    @Test void abstentionIsNotATieAndLegacyVotesAreConservativelyCommunity() {
        var owner=user();String v=version(owner),a=artifact(owner,v,"A"),b=artifact(owner,v,"B");
        vote(user(),v,a,b,"ABSTAIN");var empty=board(v);assertThat(empty.abstentions()).isEqualTo(1);assertThat(empty.participants()).isZero();assertThat(empty.evaluatedModels()).isZero();
        String id=vote(user(),v,a,b,"TIE");db.jdbc.update("update blind_pairs set ranking_eligible=true where id=?",id);
        var tied=board(v);assertThat(tied.participants()).isEqualTo(1);assertThat(tied.comparisons()).isEqualTo(1);assertThat(tied.anonymousParticipants()).isZero();
        assertThat(tied.entries()).allSatisfy(r->{assertThat(r.score()).isCloseTo(50,within(1e-8));assertThat(r.rank()).isEqualTo(1);});
        assertThat(preferences.version(v,COMMUNITY,ANONYMOUS).comparisons()).isZero();
    }

    @Test void hiddenSameModelUnsubmittedAndMixedProvenancePairsDoNotAffectLiveScores() {
        var owner=user();String v=version(owner),a=artifact(owner,v,"A"),copy=artifact(owner,v,"A"),b=artifact(owner,v,"B"),c=artifact(owner,v,"Platform");
        db.jdbc.update("update submissions set provenance='PLATFORM_CONTROLLED' where id=?",c);
        vote(user(),v,a,copy,"LEFT");vote(user(),v,a,b,null);vote(user(),v,a,c,"RIGHT");String id=vote(user(),v,a,b,"LEFT");
        assertThat(board(v).comparisons()).isEqualTo(1);
        db.jdbc.update("update submissions set status='HIDDEN' where id=?",b);
        assertThat(board(v).comparisons()).isZero();assertThat(board(v).participants()).isZero();assertThat(board(v).entries()).hasSize(1);
        assertThat(str(db.one("select choice from blind_pairs where id=?",id),"choice")).isEqualTo("LEFT");
    }

    @Test void pendingIdentityMergeImmediatelyRegroupsPreferencesWithoutEditingArtifacts() {
        var owner=user();String v=version(owner),a=artifact(owner,v,"Unconfirmed A"),b=artifact(owner,v,"Confirmed B");vote(user(),v,a,b,"LEFT");
        var admin=new Actor(owner.id(),"fixture","ADMIN");var pending=models.forSubmission(a);
        var confirmed=models.create(admin,new ModelIdentityService.Input("Canonical A","Fixture","v1","","Synthetic",null,"CONFIRMED","Synthetic test"));
        String hash=str(db.one("select content_hash from submissions where id=?",a),"content_hash");
        models.merge(admin,pending.id(),new ModelIdentityService.MergeInput(confirmed.id(),models.revision(),"Synthetic mapping correction"));
        var row=model(board(v),"Canonical A");assertThat(row.modelIdentityId()).isEqualTo(confirmed.id());assertThat(row.score()).isNotNull();
        assertThat(str(db.one("select content_hash from submissions where id=?",a),"content_hash")).isEqualTo(hash);
    }

    @Test void numericalFitResidualDoesNotSplitMathematicallyTiedModels() {
        var owner=user();var voter=user();String v=version(owner),a=artifact(owner,v,"A"),b=artifact(owner,v,"B"),c=artifact(owner,v,"C");
        vote(voter,v,a,b,"LEFT");vote(voter,v,c,b,"LEFT");vote(voter,v,a,c,"TIE");
        var live=board(v);assertThat(model(live,"A").score()).isCloseTo(model(live,"C").score(),within(1e-6));
        assertThat(model(live,"A").rank()).isEqualTo(1);assertThat(model(live,"C").rank()).isEqualTo(1);assertThat(model(live,"B").rank()).isEqualTo(3);
    }

    @Test void rawRecordsOpponentsAndWeightedEvidenceUseTheSameEligibilityFilters() {
        var owner=user();var voter=user();String v=version(owner),a=artifact(owner,v,"A"),b=artifact(owner,v,"B"),c=artifact(owner,v,"C");
        String copy=artifact(owner,v,"A"),hidden=artifact(owner,v,"Hidden");
        vote(voter,v,a,b,"LEFT");vote(voter,v,copy,b,"RIGHT");vote(voter,v,c,a,"TIE");
        vote(user(),v,a,b,"ABSTAIN");vote(user(),v,a,copy,"LEFT");vote(user(),v,a,hidden,"LEFT");
        db.jdbc.update("update submissions set status='HIDDEN' where id=?",hidden);
        var board=board(v);var row=model(board,"A");
        assertThat(board.comparisons()).isEqualTo(3);assertThat(board.abstentions()).isEqualTo(1);
        assertThat(row.wins()).isEqualTo(1);assertThat(row.ties()).isEqualTo(1);assertThat(row.losses()).isEqualTo(1);
        assertThat(row.winRate()).isEqualTo(50.0);assertThat(row.opponents()).isEqualTo(2);
        assertThat(row.effectiveComparisons()).isEqualTo(2);assertThat(row.participants()).isEqualTo(1);
        assertThat(board.entries()).allSatisfy(r->assertThat(r.wins()+r.ties()+r.losses()).isEqualTo(r.comparisons()));
        var admin=new Actor(owner.id(),"fixture","ADMIN");
        models.update(admin,models.forSubmission(a).id(),new ModelIdentityService.Input("A","Fixture","v1","","Synthetic",null,"CONFIRMED","Synthetic confirmation"));
        models.merge(admin,models.forSubmission(b).id(),new ModelIdentityService.MergeInput(models.forSubmission(a).id(),models.revision(),"Synthetic correction"));
        var merged=board(v);assertThat(merged.comparisons()).isEqualTo(1);
        assertThat(model(merged,"A").opponents()).isEqualTo(1);
        assertThat(model(merged,"A").effectiveComparisons()).isEqualTo(1);
        assertThat(model(merged,"A").ties()).isEqualTo(1);
    }

    @Test void disabledVoterIsExcludedWithoutChangingSealedVotesAndRestoresWhenEnabled() {
        var owner=user();var voter=user();String v=version(owner),a=artifact(owner,v,"A"),b=artifact(owner,v,"B");
        String pair=vote(voter,v,a,b,"LEFT");
        var original=db.one("select * from blind_pairs where id=?",pair);
        assertThat(board(v).participants()).isEqualTo(1);assertThat(reviews.statistics(v).completedVotes()).isEqualTo(1);
        db.jdbc.update("update user_accounts set disabled=true where id=?",voter.id());
        assertThat(board(v).participants()).isZero();assertThat(board(v).comparisons()).isZero();
        assertThat(board(v).entries()).allSatisfy(r->assertThat(r.score()).isNull());
        assertThat(reviews.statistics(v).completedVotes()).isZero();
        assertThat(db.one("select * from blind_pairs where id=?",pair)).isEqualTo(original);
        db.jdbc.update("update user_accounts set disabled=false where id=?",voter.id());
        assertThat(board(v).comparisons()).isEqualTo(1);assertThat(reviews.statistics(v).completedVotes()).isEqualTo(1);
    }

    @Test void withdrawnVersionsAndInvalidFiltersFailAtPublicBoundary() throws Exception {
        String v=version(user());
        mvc.perform(get("/api/v1/rankings/versions/"+v+"/preferences?source=INVALID")).andExpect(status().isBadRequest());
        db.jdbc.update("update benchmark_versions set status='WITHDRAWN' where id=?",v);
        mvc.perform(get("/api/v1/rankings/versions/"+v+"/preferences")).andExpect(status().isNotFound());
    }
}

