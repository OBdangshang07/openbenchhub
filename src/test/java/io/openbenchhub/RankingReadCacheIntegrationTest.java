package io.openbenchhub;

import io.openbenchhub.auth.Actor;
import io.openbenchhub.benchmark.*;
import io.openbenchhub.common.*;
import io.openbenchhub.model.ModelIdentityService;
import io.openbenchhub.ranking.*;
import io.openbenchhub.submission.*;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.*;
import org.springframework.transaction.support.TransactionTemplate;
import static io.openbenchhub.common.Db.*;
import static org.assertj.core.api.Assertions.*;
import static org.awaitility.Awaitility.await;

/** Committed real-MySQL fixtures: ordinary transactional tests deliberately bypass caching. */
@SpringBootTest @ActiveProfiles("test")
class RankingReadCacheIntegrationTest {
    @Autowired Db db;@Autowired Json json;@Autowired Audit audit;
    @Autowired RankingReadCache cache;@Autowired LiveRankingService live;
    @Autowired PreferenceRankingService preferences;@Autowired RankingService ranks;
    @Autowired ModelIdentityService models;@Autowired SubmissionService submissions;
    @Autowired PlatformTransactionManager transactions;@Autowired MeterRegistry meters;
    private <T> T read(Supplier<T> action){var tx=new TransactionTemplate(transactions);tx.setReadOnly(true);tx.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);return tx.execute(status->action.get());}
    private void write(Runnable action){new TransactionTemplate(transactions).executeWithoutResult(status->action.run());}
    private double counter(String outcome){var c=meters.find("obh.rankings.cache").tag("outcome",outcome).counter();return c==null?0:c.count();}
    private Actor user(){String id=id();db.jdbc.update("insert into user_accounts(id,created_at,login,password_hash,role,disabled,display_name) values (?,?,?,?, 'USER',false,'Synthetic cache fixture')",id,now(),"cache-"+id,"unused-fixture");return new Actor(id,"fixture","USER");}
    private record Fixture(String version,String a,String b,Actor owner) {}
    @BeforeEach void isolate(){write(()->{db.jdbc.update("update benchmarks set active=false");db.rankingsChanged();});}
    @AfterEach void leaveNoActiveFixtures(){write(()->{db.jdbc.update("update benchmarks set active=false where slug like 'cache-%'");db.rankingsChanged();});}
    private Fixture fixture(){
        final Fixture[] result=new Fixture[1];
        write(()->{
            Actor owner=user();String family=id(),version=id();
            var spec=new BenchmarkSpec("Synthetic cache fixture","Never a real model score",BenchmarkSpec.Category.FRONTEND,BenchmarkSpec.Kind.HOSTED,"Fixture task","CC0-1.0","test",null,null,List.of("test-fixture"),List.of(),new BenchmarkSpec.Output(BenchmarkSpec.OutputKind.TEXT,List.of()),new BenchmarkSpec.Permissions(false,false,false,List.of()),new BenchmarkSpec.Limits(100,1,1000),new BenchmarkSpec.EvaluationRule(BenchmarkSpec.EvaluationMode.HUMAN_PAIRWISE,List.of(),"Fixture rules"));
            db.jdbc.update("insert into benchmarks values (?,?,?,?,true)",family,now(),owner.id(),"cache-"+family);
            db.jdbc.update("insert into benchmark_versions(id,created_at,benchmark_id,number,status,title,category,kind,spec_json,manifest_hash,review_note,published_at,revision) values (?,?,?,'1.0.0','PUBLISHED',?,'FRONTEND','HOSTED',?,?,'',?,0)",version,now(),family,spec.title(),json.write(spec),Json.hash(version),now());
            String a=artifact(owner,version,"Cache Model A"),b=artifact(owner,version,"Cache Model B");
            for(int n=0;n<3;n++)vote(user(),version,a,b);
            audit.record(owner.id(),"CACHE_FIXTURE_CREATED",version,"Isolated test only");result[0]=new Fixture(version,a,b,owner);
        });return result[0];
    }
    private String artifact(Actor owner,String version,String name){
        String id=id();var run=new RunConfig(name,null,null,null,null,null,null,null,null,null);
        db.jdbc.update("insert into submissions(id,created_at,version_id,owner_id,status,idempotency_key,request_hash,content_hash,run_config_json,provenance,leaderboard_eligibility,text_content,sealed_at,moderation_note,revision) values (?,?,?,?,'SEALED',?,?,?,?,'SELF_REPORTED','COMMUNITY_ONLY','Synthetic cache artifact',?,'',0)",id,now(),version,owner.id(),id,Json.hash(id),Json.hash(id),json.write(run),now());
        models.assign(owner,id,name,null,null);return id;
    }
    private void vote(Actor voter,String version,String a,String b){db.jdbc.update("insert into blind_pairs(id,created_at,user_id,version_id,left_id,right_id,pair_key,expires_at,choice,voted_at,ranking_eligible,revision) values (?,?,?,?,?,?,?,?,'LEFT',?,false,0)",id(),now(),voter.id(),version,a,b,a+":"+b,now(),now());}
    private LiveRankingService.LiveBoard board(){return live.board(LiveRankingService.Scope.GLOBAL,null,RankingService.Track.COMMUNITY,LiveRankingService.Metric.PREFERENCE,PreferenceRankingService.Source.ALL);}

    @Test void warmReadsRoundTripWithoutRecomputingAndCommittedVotesInvalidate(){
        var f=fixture();var first=board();assertThat(first.entries()).hasSize(2);double hits=counter("hit");
        assertThat(board()).isEqualTo(first);assertThat(counter("hit")).isGreaterThan(hits);
        var preference=preferences.version(f.version,RankingService.Track.COMMUNITY,PreferenceRankingService.Source.ALL);
        assertThat(preferences.version(f.version,RankingService.Track.COMMUNITY,PreferenceRankingService.Source.ALL)).isEqualTo(preference);
        var rules=ranks.version(f.version,RankingService.Track.COMMUNITY);assertThat(ranks.version(f.version,RankingService.Track.COMMUNITY)).isEqualTo(rules);
        write(()->{var voter=user();vote(voter,f.version,f.a,f.b);audit.record(voter.id(),"PAIR_VOTED",f.a,"Synthetic fixture");});
        var updated=board();assertThat(updated.asOf()).isAfter(first.asOf());assertThat(updated.entries().getFirst().participants()).isEqualTo(4);
    }
    @Test void hidingPublishedArtifactDoesNotLeakAWarmRanking(){
        var f=fixture();assertThat(board().entries()).hasSize(2);
        submissions.hideOwn(f.owner,f.a);
        assertThat(board().entries()).isEmpty();
        assertThat(preferences.version(f.version,RankingService.Track.COMMUNITY,PreferenceRankingService.Source.ALL).entries()).allSatisfy(r->assertThat(r.score()).isNull());
    }
    @Test void rollbackDoesNotInvalidateAndWritableTransactionsNeverPopulateSharedCache(){
        String key=id();AtomicInteger calls=new AtomicInteger();
        assertThat(read(()->cache.get(key,String.class,()->{calls.incrementAndGet();return "public";}))).isEqualTo("public");
        long revision=db.jdbc.queryForObject("select sum(revision) from ranking_read_revision",Long.class);
        new TransactionTemplate(transactions).executeWithoutResult(status->{audit.record(user().id(),"CACHE_ROLLBACK",key,"Synthetic fixture");assertThat(cache.get(key,String.class,()->"private-uncommitted")).isEqualTo("private-uncommitted");status.setRollbackOnly();});
        assertThat(db.jdbc.queryForObject("select sum(revision) from ranking_read_revision",Long.class)).isEqualTo(revision);
        assertThat(read(()->cache.get(key,String.class,()->{calls.incrementAndGet();return "wrong";}))).isEqualTo("public");assertThat(calls).hasValue(1);
    }
    @Test void concurrentIdenticalReadsShareOneCalculation()throws Exception{
        String key=id();var ready=new CountDownLatch(1);var release=new CountDownLatch(1);AtomicInteger calls=new AtomicInteger();var pool=Executors.newFixedThreadPool(2);double joins=counter("joined");
        Supplier<String> load=()->{calls.incrementAndGet();ready.countDown();awaitLatch(release);return "shared";};
        try{
            var one=pool.submit(()->read(()->cache.get(key,String.class,load)));assertThat(ready.await(5,TimeUnit.SECONDS)).isTrue();
            var two=pool.submit(()->read(()->cache.get(key,String.class,load)));
            await().atMost(java.time.Duration.ofSeconds(5)).until(()->counter("joined")>joins);release.countDown();
            assertThat(one.get(5,TimeUnit.SECONDS)).isEqualTo("shared");assertThat(two.get(5,TimeUnit.SECONDS)).isEqualTo("shared");assertThat(calls).hasValue(1);
        }finally{release.countDown();pool.shutdownNow();}
    }
    @Test void anOldInFlightSnapshotCannotOverwriteANewerCommittedRevision()throws Exception{
        final String[] owner=new String[1];write(()->{owner[0]=user().id();audit.record(owner[0],"CACHE_FIXTURE_CREATED",owner[0],"");});
        String key=id();var ready=new CountDownLatch(1);var release=new CountDownLatch(1);var pool=Executors.newSingleThreadExecutor();
        Supplier<String> name=()->str(db.one("select display_name from user_accounts where id=?",owner[0]),"display_name");
        try{
            var old=pool.submit(()->read(()->cache.get(key,String.class,()->{String value=name.get();ready.countDown();awaitLatch(release);return value;})));
            assertThat(ready.await(5,TimeUnit.SECONDS)).isTrue();
            write(()->{db.jdbc.update("update user_accounts set display_name='New synthetic name' where id=?",owner[0]);audit.record(owner[0],"ACCOUNT_UPDATED",owner[0],"");});
            assertThat(read(()->cache.get(key,String.class,name))).isEqualTo("New synthetic name");release.countDown();
            assertThat(old.get(5,TimeUnit.SECONDS)).isEqualTo("Synthetic cache fixture");
            assertThat(read(()->cache.get(key,String.class,()->"wrong"))).isEqualTo("New synthetic name");
        }finally{release.countDown();pool.shutdownNow();}
    }
    @Test void changedSourceFiltersNeverShareACachedBoard(){
        var f=fixture();var all=preferences.version(f.version,RankingService.Track.COMMUNITY,PreferenceRankingService.Source.ALL);
        assertThat(all.comparisons()).isEqualTo(3);
        assertThat(preferences.version(f.version,RankingService.Track.COMMUNITY,PreferenceRankingService.Source.ANONYMOUS).comparisons()).isZero();
        assertThat(preferences.version(f.version,RankingService.Track.COMMUNITY,PreferenceRankingService.Source.ALL)).isEqualTo(all);
    }
    @Test void voteExclusionAndModelCorrectionsInvalidateAlreadyWarmPublicResults(){
        var f=fixture();var warm=board();String model=warm.entries().getFirst().modelIdentityId();
        write(()->{db.jdbc.update("update model_identities set display_name='Corrected synthetic model' where id=?",model);audit.record(f.owner.id(),"MODEL_IDENTITY_UPDATED",model,"Synthetic correction");});
        assertThat(board().entries()).extracting(LiveRankingService.LiveRow::model).contains("Corrected synthetic model");
        String voter=str(db.one("select user_id from blind_pairs where version_id=? limit 1",f.version),"user_id");
        write(()->{db.jdbc.update("update user_accounts set votes_excluded=true where id=?",voter);audit.record(f.owner.id(),"ACCOUNT_VOTES_EXCLUDED",voter,"Synthetic exclusion");});
        assertThat(board().entries()).isEmpty();
        assertThat(preferences.version(f.version,RankingService.Track.COMMUNITY,PreferenceRankingService.Source.ALL).participants()).isEqualTo(2);
        write(()->{db.jdbc.update("update user_accounts set votes_excluded=false where id=?",voter);audit.record(f.owner.id(),"ACCOUNT_VOTES_RESTORED",voter,"Synthetic restore");});
        assertThat(board().entries()).hasSize(2);
    }
    private static void awaitLatch(CountDownLatch latch){try{if(!latch.await(8,TimeUnit.SECONDS))throw new IllegalStateException("Fixture release timed out");}catch(InterruptedException ex){Thread.currentThread().interrupt();throw new IllegalStateException(ex);}}
}
