package io.openbenchhub;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.openbenchhub.common.Db;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** Global matching tests isolate catalog visibility only in the real test MySQL database. */
@SpringBootTest @AutoConfigureMockMvc @ActiveProfiles("test")
class QuickComparisonIntegrationTest {
    @Autowired MockMvc mvc; @Autowired ObjectMapper mapper; @Autowired Db db;
    List<String> previouslyActive;
    @BeforeEach void isolateCatalog() {
        previouslyActive=db.jdbc.queryForList("select id from benchmarks where active=true",String.class);
        db.jdbc.update("update benchmarks set active=false where active=true");
    }
    @AfterEach void restoreCatalog() {
        db.jdbc.update("update benchmarks set active=false where active=true");
        for(String id:previouslyActive) db.jdbc.update("update benchmarks set active=true where id=?",id);
    }
    private JsonNode call(MockHttpServletRequestBuilder request,String token,Object body,int expected)throws Exception {
        if(token!=null)request.header("Authorization","Bearer "+token);
        request.with(r->{r.setRemoteAddr("quick-test-"+UUID.randomUUID());return r;});
        if(body!=null)request.contentType("application/json").content(mapper.writeValueAsBytes(body));
        var response=mvc.perform(request).andReturn().getResponse();
        String text=response.getContentAsString(StandardCharsets.UTF_8);
        assertThat(response.getStatus()).as(text).isEqualTo(expected);
        if(expected==200 && request.buildRequest(mvc.getDispatcherServlet().getServletContext()).getRequestURI().endsWith("quick-start"))
            assertThat(response.getHeader("Cache-Control")).contains("no-store");
        return text.isBlank()?mapper.createObjectNode():mapper.readTree(text);
    }
    private JsonNode user(boolean admin)throws Exception {
        var s=call(post("/api/v1/auth/register"),null,Map.of("login","quick_"+UUID.randomUUID().toString().replace("-",""),"password","abcdef"),201);
        if(admin)db.jdbc.update("update user_accounts set role='ADMIN' where id=?",s.at("/user/id").asText());
        return s;
    }
    private String token(JsonNode user){return user.path("accessToken").asText();}
    private JsonNode version(String admin)throws Exception {
        var draft=call(post("/api/v1/benchmarks"),admin,Map.of("spec",Map.of("title","Synthetic quick comparison "+UUID.randomUUID(),
            "category","WRITING","prompt","Synthetic: compare the clarity of these short texts.","output",Map.of("kind","TEXT"))),201);
        return publish(admin,draft);
    }
    private JsonNode publish(String admin,JsonNode draft)throws Exception {
        String id=draft.path("id").asText();call(post("/api/v1/versions/"+id+"/request-review"),admin,null,200);
        return call(post("/api/v1/admin/versions/"+id+"/review"),admin,Map.of("approve",true),200);
    }
    private JsonNode submission(String owner,JsonNode version)throws Exception {
        var draft=call(post("/api/v1/versions/"+version.path("id").asText()+"/submissions").header("Idempotency-Key","quick-"+UUID.randomUUID()),owner,
            Map.of("manifestHash",version.path("manifestHash").asText(),"run",Map.of("model","Synthetic quick model "+UUID.randomUUID()),"textContent","Synthetic quick artifact "+UUID.randomUUID()),201);
        return call(post("/api/v1/submissions/"+draft.path("id").asText()+"/seal"),owner,null,200);
    }
    private JsonNode quick(String user)throws Exception {return call(post("/api/v1/comparisons/quick-start"),user,Map.of(),200);}
    private int rounds(JsonNode user) {return db.jdbc.queryForObject("select count(*) from comparison_rounds where user_id=?",Integer.class,user.at("/user/id").asText());}
    @Test void findsARealPairWithoutLeaderboardSamplesAndReusesAcrossRequests()throws Exception {
        var admin=user(true);var owner=user(false);var voter=user(false);var v=version(token(admin));
        var a=submission(token(owner),v);var b=submission(token(owner),v);
        var result=quick(token(voter));assertThat(result.path("code").asText()).isEqualTo("MATCHED");
        assertThat(result.path("versionId")).isEqualTo(v.path("id"));assertThat(result.at("/round/pair").isNull()).isFalse();
        assertThat(result.at("/round/results")).isEmpty();
        assertThat(result.toString()).doesNotContain(a.path("id").asText(),b.path("id").asText(),a.at("/run/model").asText(),b.at("/run/model").asText());
        var again=quick(token(voter));assertThat(again.path("code").asText()).isEqualTo("RESUMED");
        assertThat(again.at("/round/id")).isEqualTo(result.at("/round/id"));
        assertThat(again.at("/round/pair/id")).isEqualTo(result.at("/round/pair/id"));assertThat(rounds(voter)).isEqualTo(1);
    }
    @Test void twentyOwnWorksExplainExclusionAndOfferExplicitCommunityWithoutEmptyRound()throws Exception {
        var admin=user(true);var owner=user(false);var v=version(token(admin));
        for(int i=0;i<20;i++)submission(token(owner),v);
        var result=quick(token(owner));assertThat(result.path("code").asText()).isEqualTo("OWN_SUBMISSIONS_EXCLUDED");
        assertThat(result.path("message").asText()).contains("均由你上传");assertThat(result.path("communityVersionId")).isEqualTo(v.path("id"));
        assertThat(result.path("round").isNull()).isTrue();assertThat(rounds(owner)).isZero();
        var status=call(get("/api/v1/versions/"+v.path("id").asText()+"/comparison-status"),token(owner),null,200);
        assertThat(status.path("message").asText()).contains("20","均由你上传");
    }
    @Test void knownSourcesAreFilteredGloballyAndCannotResumeAnonymousPair()throws Exception {
        var admin=user(true);var owner=user(false);var voter=user(false);var v=version(token(admin));
        var a=submission(token(owner),v);var b=submission(token(owner),v);var first=quick(token(voter));
        call(get("/api/v1/submissions/"+a.path("id").asText()),token(voter),null,200);
        call(get("/api/v1/submissions/"+b.path("id").asText()),token(voter),null,200);
        var empty=quick(token(voter));assertThat(empty.path("code").asText()).isEqualTo("NO_UNSEEN_PAIRS");
        assertThat(empty.path("round").isNull()).isTrue();assertThat(rounds(voter)).isEqualTo(1);
        var denied=call(post("/api/v1/pairs/"+first.at("/round/pair/id").asText()+"/vote"),token(voter),Map.of("choice","LEFT"),409);
        assertThat(denied.path("code").asText()).isEqualTo("PAIR_SOURCE_KNOWN");
    }
    @Test void advancesVotedRoundAndRenewsExpiredCurrentPair()throws Exception {
        var admin=user(true);var owner=user(false);var voter=user(false);var v=version(token(admin));
        for(int i=0;i<6;i++)submission(token(owner),v);
        var first=quick(token(voter));String pid=first.at("/round/pair/id").asText();
        db.jdbc.update("update blind_pairs set expires_at=date_sub(utc_timestamp(6),interval 1 second) where id=?",pid);
        assertThat(quick(token(voter)).at("/round/pair/id").asText()).isEqualTo(pid);
        call(post("/api/v1/pairs/"+pid+"/vote"),token(voter),Map.of("choice","LEFT"),200);
        var next=quick(token(voter));assertThat(next.at("/round/id")).isEqualTo(first.at("/round/id"));
        assertThat(next.at("/round/completedPairs").asInt()).isEqualTo(1);assertThat(next.at("/round/pair/id").asText()).isNotEqualTo(pid);
        assertThat(next.at("/round/results")).isEmpty();
    }
    @Test void continuePrefersAnotherFamilyAndDoesNotRevealOrDiscardExistingVotes()throws Exception {
        var admin=user(true);var owner=user(false);var voter=user(false);
        var a=version(token(admin));submission(token(owner),a);submission(token(owner),a);
        var first=quick(token(voter));call(post("/api/v1/pairs/"+first.at("/round/pair/id").asText()+"/vote"),token(voter),Map.of("choice","TIE"),200);
        call(post("/api/v1/comparison-rounds/"+first.at("/round/id").asText()+"/reveal"),token(voter),null,200);
        var b=version(token(admin));submission(token(owner),b);submission(token(owner),b);
        var next=call(post("/api/v1/comparisons/quick-start"),token(voter),Map.of("avoidVersionId",a.path("id").asText()),200);
        assertThat(next.path("versionId")).isEqualTo(b.path("id"));
        assertThat(db.jdbc.queryForObject("select count(*) from blind_pairs where user_id=? and choice is not null",Integer.class,voter.at("/user/id").asText())).isEqualTo(1);
    }
    @Test void latestUsableVersionWinsAndOlderActiveRoundRemainsPinned()throws Exception {
        var admin=user(true);var owner=user(false);var voter=user(false);var secondVoter=user(false);var old=version(token(admin));
        submission(token(owner),old);submission(token(owner),old);var first=quick(token(voter));
        var newer=publish(token(admin),call(post("/api/v1/benchmarks/"+old.path("slug").asText()+"/versions"),token(admin),
            Map.of("number","1.1.0","spec",old.path("spec")),201));
        // A new empty version must not mask an older usable one.
        assertThat(quick(token(secondVoter)).path("versionId")).isEqualTo(old.path("id"));
        var thirdVoter=user(false);submission(token(owner),newer);submission(token(owner),newer);
        assertThat(quick(token(thirdVoter)).path("versionId")).isEqualTo(newer.path("id"));
        assertThat(quick(token(voter)).at("/round/id")).isEqualTo(first.at("/round/id"));
    }
    @Test void hiddenArtifactsAndIncompatibleSourcesDoNotAllocateRounds()throws Exception {
        var admin=user(true);var owner=user(false);var voter=user(false);var v=version(token(admin));
        var a=submission(token(owner),v);var b=submission(token(owner),v);
        db.jdbc.update("update submissions set provenance='PLATFORM_CONTROLLED' where id=?",b.path("id").asText());
        assertThat(quick(token(voter)).path("code").asText()).isEqualTo("NO_COMPATIBLE_PAIRS");assertThat(rounds(voter)).isZero();
        db.jdbc.update("update submissions set status='HIDDEN' where id=?",a.path("id").asText());
        assertThat(quick(token(voter)).path("code").asText()).isEqualTo("INSUFFICIENT_COMPARABLE_SUBMISSIONS");assertThat(rounds(voter)).isZero();
    }
    @Test void concurrentGlobalStartsReturnOneRoundAndRequireAuthentication()throws Exception {
        call(post("/api/v1/comparisons/quick-start"),null,Map.of(),401);
        var admin=user(true);var owner=user(false);var voter=user(false);var v=version(token(admin));submission(token(owner),v);submission(token(owner),v);
        call(post("/api/v1/comparisons/quick-start"),token(voter),Map.of("avoidVersionId","invalid"),400);
        try(var executor=java.util.concurrent.Executors.newFixedThreadPool(3)) {
            var tasks=List.<java.util.concurrent.Callable<JsonNode>>of(()->quick(token(voter)),()->quick(token(voter)),()->quick(token(voter)));
            var results=executor.invokeAll(tasks);var first=results.getFirst().get();
            for(var result:results)assertThat(result.get().at("/round/id")).isEqualTo(first.at("/round/id"));
            assertThat(rounds(voter)).isEqualTo(1);
        }
    }
}
