package io.openbenchhub;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.openbenchhub.common.Db;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** Real API requests against isolated MySQL, with explicitly synthetic, unique fixtures. */
@SpringBootTest @AutoConfigureMockMvc @ActiveProfiles("test")
class AnonymousRoundsIntegrationTest {
    @Autowired MockMvc mvc; @Autowired ObjectMapper mapper; @Autowired Db db;
    private JsonNode call(MockHttpServletRequestBuilder request,String token,Object body,int expected)throws Exception {
        if(token!=null)request.header("Authorization","Bearer "+token);
        request.with(r->{r.setRemoteAddr("comparison-test-"+UUID.randomUUID());return r;});
        if(body!=null)request.contentType("application/json").content(mapper.writeValueAsBytes(body));
        var response=mvc.perform(request).andReturn().getResponse();
        String text=response.getContentAsString(StandardCharsets.UTF_8);
        assertThat(response.getStatus()).as(text).isEqualTo(expected);
        if(request.buildRequest(mvc.getDispatcherServlet().getServletContext()).getRequestURI().endsWith("/comparison-status") && expected==200)
            assertThat(response.getHeader("Cache-Control")).contains("no-store");
        return text.isBlank()?mapper.createObjectNode():mapper.readTree(text);
    }
    private String user(boolean admin)throws Exception {
        var session=call(post("/api/v1/auth/register"),null,Map.of("login","comp_"+UUID.randomUUID().toString().replace("-",""),"password","abcdef"),201);
        if(admin)db.jdbc.update("update user_accounts set role='ADMIN' where id=?",session.at("/user/id").asText());
        return session.path("accessToken").asText();
    }
    private JsonNode version(String admin,String output)throws Exception {
        var spec=Map.of("title","社区对比隔离测试","category","WRITING","prompt","写一段说明。","output",Map.of("kind",output));
        var draft=call(post("/api/v1/benchmarks"),admin,Map.of("spec",spec),201);String id=draft.path("id").asText();
        call(post("/api/v1/versions/"+id+"/request-review"),admin,null,200);
        return call(post("/api/v1/admin/versions/"+id+"/review"),admin,Map.of("approve",true),200);
    }
    private JsonNode submission(String owner,JsonNode version)throws Exception { return submission(owner,version,"合成作品内容 "+UUID.randomUUID()); }
    private JsonNode submission(String owner,JsonNode version,String content)throws Exception {
        String id=version.path("id").asText();
        var draft=call(post("/api/v1/versions/"+id+"/submissions").header("Idempotency-Key","comparison-"+UUID.randomUUID()),owner,
            Map.of("manifestHash",version.path("manifestHash").asText(),"run",Map.of("model","Synthetic comparison "+UUID.randomUUID()),"textContent",content),201);
        return call(post("/api/v1/submissions/"+draft.path("id").asText()+"/seal"),owner,null,200);
    }
    private JsonNode start(String voter,JsonNode version,String mode)throws Exception {
        return call(post("/api/v1/versions/"+version.path("id").asText()+"/comparison-rounds"),voter,Map.of("mode",mode),200);
    }
    private String path(JsonNode round) {return "/api/v1/comparison-rounds/"+round.path("id").asText();}
    private JsonNode vote(String voter,JsonNode round,int status)throws Exception {
        return call(post("/api/v1/pairs/"+round.at("/pair/id").asText()+"/vote"),voter,Map.of("choice","LEFT"),status);
    }
    @Test void fivePairRoundNeverLeaksIdentityBeforeExplicitRevealAndResumesAcrossRequests()throws Exception {
        String admin=user(true),owner=user(false),voter=user(false),outsider=user(false);var v=version(admin,"TEXT");
        var artifacts=new ArrayList<JsonNode>();for(int i=0;i<12;i++) artifacts.add(submission(owner,v));
        var round=start(voter,v,"ANONYMOUS");String rid=round.path("id").asText();Set<String> shown=new HashSet<>();
        for(int i=0;i<5;i++) {
            assertThat(round.path("results")).isEmpty();
            for(var artifact:artifacts) assertThat(round.toString()).doesNotContain(artifact.path("id").asText(),artifact.at("/run/model").asText());
            assertThat(shown.add(round.at("/pair/left/textContent").asText())).isTrue();
            assertThat(shown.add(round.at("/pair/right/textContent").asText())).isTrue();
            var receipt=vote(voter,round,200);assertThat(receipt.has("leftSubmissionId")).isFalse();assertThat(receipt.has("rightSubmissionId")).isFalse();
            var resumed=start(voter,v,"ANONYMOUS");assertThat(resumed.path("id").asText()).isEqualTo(rid);assertThat(resumed.path("vote")).isEqualTo(receipt);
            assertThat(resumed.path("completedPairs").asInt()).isEqualTo(i+1);
            if(i<4) round=call(post(path(round)+"/next"),voter,null,200);
        }
        round=call(get(path(round)),voter,null,200);assertThat(round.path("canContinue").asBoolean()).isFalse();
        assertThat(call(post(path(round)+"/next"),voter,null,200).path("issuedPairs").asInt()).isEqualTo(5);
        call(get(path(round)),outsider,null,403);call(post(path(round)+"/reveal"),outsider,null,403);
        var revealed=call(post(path(round)+"/reveal"),voter,null,200);assertThat(revealed.path("status").asText()).isEqualTo("REVEALED");
        assertThat(revealed.path("pair").isNull()).isTrue();assertThat(revealed.path("results")).hasSize(5);
        assertThat(revealed.at("/results/0/left/model").asText()).startsWith("Synthetic comparison");
        assertThat(call(post(path(round)+"/reveal"),voter,null,200)).isEqualTo(revealed);
        call(post(path(round)+"/next"),voter,null,409);vote(voter,round,200); // sealed receipt stays idempotent
        var fresh=start(voter,v,"ANONYMOUS");assertThat(fresh.path("id").asText()).isNotEqualTo(rid);
        assertThat(shown).doesNotContain(fresh.at("/pair/left/textContent").asText(),fresh.at("/pair/right/textContent").asText());
    }
    @Test void detailsAndIdenticalTextBecomeKnownAcrossDevicesButCommunityRemainsAvailable()throws Exception {
        String admin=user(true),owner=user(false),voter=user(false);var v=version(admin,"TEXT");var a=submission(owner,v);var b=submission(owner,v);
        var round=start(voter,v,"ANONYMOUS");
        call(get("/api/v1/submissions/"+a.path("id").asText()),voter,null,200);
        assertThat(vote(voter,round,409).path("code").asText()).isEqualTo("PAIR_SOURCE_KNOWN");
        var duplicate=submission(owner,v,a.path("textContent").asText());
        assertThat(call(get("/api/v1/versions/"+v.path("id").asText()+"/comparison-status"),voter,null,200).path("availableSubmissions").asInt()).isEqualTo(1);
        var resumed=start(voter,v,"ANONYMOUS");assertThat(resumed.path("pair").isNull()).isTrue();
        var end=call(post(path(round)+"/reveal"),voter,null,200);assertThat(end.at("/results/0/choice").isNull()).isTrue();
        assertThat(start(voter,v,"ANONYMOUS").path("pair").isNull()).isTrue();
        var community=start(voter,v,"COMMUNITY");assertThat(community.path("pair").isNull()).isFalse();
        assertThat(community.at("/pair/rankingEligible").asBoolean()).isFalse();vote(voter,community,200);
        var own=start(owner,v,"ANONYMOUS");assertThat(own.path("pair").isNull()).isTrue();
        var ownCommunity=start(owner,v,"COMMUNITY");assertThat(ownCommunity.at("/pair/rankingEligible").asBoolean()).isFalse();vote(owner,ownCommunity,200);
    }
    @Test void expiredPairsRenewWithoutLosingVotesAndHiddenResultsStayHidden()throws Exception {
        String admin=user(true),owner=user(false),voter=user(false);var v=version(admin,"TEXT");
        for(int i=0;i<4;i++)submission(owner,v);
        var round=start(voter,v,"ANONYMOUS");String pid=round.at("/pair/id").asText();
        db.jdbc.update("update blind_pairs set expires_at=date_sub(utc_timestamp(6),interval 1 second) where id=?",pid);
        assertThat(vote(voter,round,410).path("code").asText()).isEqualTo("PAIR_EXPIRED");
        var renewed=call(post(path(round)+"/next"),voter,null,200);assertThat(renewed.at("/pair/id").asText()).isEqualTo(pid);vote(voter,renewed,200);
        var second=call(post(path(round)+"/next"),voter,null,200);
        String hidden=Db.str(db.one("select left_id from blind_pairs where id=?",second.at("/pair/id").asText()),"left_id");
        call(post("/api/v1/admin/submissions/"+hidden+"/hide"),admin,Map.of("note","Synthetic round visibility test"),204);
        vote(voter,second,404);
        var revealed=call(post(path(round)+"/reveal"),voter,null,200);
        assertThat(revealed.path("completedPairs").asInt()).isEqualTo(1);
        assertThat(revealed.at("/results/1/left/available").asBoolean()).isFalse();assertThat(revealed.toString()).doesNotContain(hidden);
        assertThat(vote(voter,second,409).path("code").asText()).isEqualTo("ROUND_CLOSED");
    }
    private JsonNode fileSubmission(String owner,JsonNode v,byte[] bytes)throws Exception {
        var file=new org.springframework.mock.web.MockMultipartFile("file","index.html","text/html",bytes);
        var asset=call(multipart("/api/v1/assets").file(file).param("purpose","SUBMISSION"),owner,null,201);
        var draft=call(post("/api/v1/versions/"+v.path("id").asText()+"/submissions").header("Idempotency-Key","round-"+UUID.randomUUID()),owner,
            Map.of("manifestHash",v.path("manifestHash").asText(),"run",Map.of("model","Synthetic file "+UUID.randomUUID()),"assetId",asset.path("id").asText()),201);
        return call(post("/api/v1/submissions/"+draft.path("id").asText()+"/seal"),owner,null,200);
    }
    @Test void sameFileHashUnderDifferentIdsCannotReenterAnonymousPoolOrCompareAgainstItself()throws Exception {
        String admin=user(true),owner=user(false),voter=user(false);var v=version(admin,"STATIC_SITE");
        byte[] bytes="<!doctype html><html><title>Synthetic artifact</title><body>same file fixture</body></html>".getBytes(StandardCharsets.UTF_8);
        var a=fileSubmission(owner,v,bytes);var copy=fileSubmission(owner,v,bytes);
        assertThat(a.path("id")).isNotEqualTo(copy.path("id"));assertThat(a.at("/asset/sha256")).isEqualTo(copy.at("/asset/sha256"));
        assertThat(start(voter,v,"ANONYMOUS").path("pair").isNull()).isTrue();
        fileSubmission(owner,v,"<!doctype html><html><body>different synthetic artifact</body></html>".getBytes(StandardCharsets.UTF_8));
        var round=call(post("/api/v1/comparison-rounds/"+start(voter,v,"ANONYMOUS").path("id").asText()+"/next"),voter,null,200);
        assertThat(round.path("pair").isNull()).isFalse();
        call(get("/api/v1/submissions/"+a.path("id").asText()),voter,null,200);
        assertThat(vote(voter,round,409).path("code").asText()).isEqualTo("PAIR_SOURCE_KNOWN");
        assertThat(call(get("/api/v1/versions/"+v.path("id").asText()+"/comparison-status"),voter,null,200).path("availableSubmissions").asInt()).isEqualTo(1);
    }
    @Test void concurrentStartsAndRevealSerializePerAccount()throws Exception {
        String admin=user(true),owner=user(false),voter=user(false);var v=version(admin,"TEXT");submission(owner,v);submission(owner,v);
        try(var executor=java.util.concurrent.Executors.newFixedThreadPool(3)) {
            var tasks=new ArrayList<java.util.concurrent.Callable<JsonNode>>();for(int i=0;i<3;i++)tasks.add(()->start(voter,v,"ANONYMOUS"));
            var starts=executor.invokeAll(tasks);var round=starts.getFirst().get();
            for(var start:starts) assertThat(start.get().path("id")).isEqualTo(round.path("id"));
            String userId=Db.str(db.one("select user_id from comparison_rounds where id=?",round.path("id").asText()),"user_id");
            assertThat(db.jdbc.queryForObject("select count(*) from comparison_rounds where user_id=? and status='ACTIVE'",Integer.class,userId)).isEqualTo(1);
            var revealTasks=List.<java.util.concurrent.Callable<JsonNode>>of(()->call(post(path(round)+"/reveal"),voter,null,200),()->call(post(path(round)+"/reveal"),voter,null,200));
            var ends=executor.invokeAll(revealTasks);assertThat(ends.get(0).get()).isEqualTo(ends.get(1).get());
            assertThat(db.jdbc.queryForObject("select count(*) from comparison_exposures where user_id=?",Integer.class,userId)).isEqualTo(2);
            assertThat(vote(voter,round,409).path("code").asText()).isEqualTo("ROUND_CLOSED");
        }
    }
    @Test void switchingModeBeforeVotingDoesNotReserveTheOnlyPairAndStillCountsOnlyOneVote()throws Exception {
        String admin=user(true),owner=user(false),voter=user(false);var v=version(admin,"TEXT");submission(owner,v);submission(owner,v);
        var anonymous=start(voter,v,"ANONYMOUS");var community=start(voter,v,"COMMUNITY");
        assertThat(community.path("pair").isNull()).isFalse();assertThat(community.at("/pair/id")).isNotEqualTo(anonymous.at("/pair/id"));
        vote(voter,community,200);
        assertThat(vote(voter,anonymous,409).path("code").asText()).isEqualTo("PAIR_ALREADY_VOTED");
        assertThat(call(get(path(anonymous)),voter,null,200).path("pair").isNull()).isTrue();
        assertThat(call(get("/api/v1/versions/"+v.path("id").asText()+"/statistics"),null,null,200).path("completedVotes").asInt()).isEqualTo(1);
        call(post(path(anonymous)+"/reveal"),voter,null,200);
        assertThat(call(get(path(community)),voter,null,200).path("completedPairs").asInt()).isEqualTo(1);
    }
}
