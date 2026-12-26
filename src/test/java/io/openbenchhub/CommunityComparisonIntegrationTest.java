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
class CommunityComparisonIntegrationTest {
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
    private JsonNode submission(String owner,JsonNode version)throws Exception {
        String id=version.path("id").asText();
        var draft=call(post("/api/v1/versions/"+id+"/submissions").header("Idempotency-Key","comparison-"+UUID.randomUUID()),owner,
            Map.of("manifestHash",version.path("manifestHash").asText(),"run",Map.of("model","Synthetic comparison "+UUID.randomUUID()),"textContent","合成作品内容 "+UUID.randomUUID()),201);
        return call(post("/api/v1/submissions/"+draft.path("id").asText()+"/seal"),owner,null,200);
    }
    @Test void minimalSameUploaderArtifactsSupportCommunityVotesAlongsideRubricWithoutChangingPublishedDefinitions()throws Exception {
        String admin=user(true),owner=user(false),voter=user(false);var v=version(admin,"TEXT");String vid=v.path("id").asText(),base="/api/v1/versions/"+vid;
        var a=submission(owner,v);var b=submission(owner,v);
        assertThat(call(get(base+"/comparison-status"),null,null,200).path("code").asText()).isEqualTo("LOGIN_REQUIRED");
        assertThat(call(get(base+"/comparison-status"),owner,null,200).path("code").asText()).isEqualTo("NO_UNSEEN_PAIRS");
        assertThat(call(get(base+"/comparison-status"),voter,null,200).path("canParticipate").asBoolean()).isTrue();
        call(post(base+"/pairs"),null,null,401);
        var ownPair=call(post(base+"/pairs?mode=COMMUNITY"),owner,null,200);
        assertThat(ownPair.path("rankingEligible").asBoolean()).isFalse();
        call(post("/api/v1/pairs/"+ownPair.path("id").asText()+"/vote"),owner,Map.of("choice","LEFT"),200);
        call(post("/api/v1/pairs/"+ownPair.path("id").asText()+"/vote"),owner,Map.of("choice","LEFT"),200);
        call(post("/api/v1/pairs/"+ownPair.path("id").asText()+"/vote"),owner,Map.of("choice","RIGHT"),409);
        var p=call(post(base+"/pairs"),voter,null,200);String pid=p.path("id").asText();
        assertThat(p.path("rankingEligible").asBoolean()).isFalse();
        assertThat(p.toString()).doesNotContain(a.path("id").asText(),b.path("id").asText(),a.at("/run/model").asText(),b.at("/run/model").asText());
        assertThat(call(post(base+"/pairs"),voter,null,200).path("id").asText()).isEqualTo(pid);
        call(post("/api/v1/pairs/"+pid+"/vote"),owner,Map.of("choice","LEFT"),403);
        call(post("/api/v1/pairs/"+pid+"/vote"),voter,Map.of("choice","TIE"),200);
        call(post("/api/v1/pairs/"+pid+"/vote"),voter,Map.of("choice","TIE"),200);
        call(post("/api/v1/pairs/"+pid+"/vote"),voter,Map.of("choice","RIGHT"),409);
        assertThat(call(get(base+"/comparison-status"),voter,null,200).path("code").asText()).isEqualTo("NO_NEW_PAIRS");
        assertThat(call(get(base+"/statistics"),null,null,200).path("completedVotes").asInt()).isEqualTo(2);
        assertThat(call(get("/api/v1/rankings/versions/"+vid),null,null,200).path("entries")).isEmpty();
        String criterion=v.at("/spec/evaluation/criteria/0/id").asText();
        call(post("/api/v1/admin/submissions/"+a.path("id").asText()+"/rubric-reviews"),admin,
            Map.of("status","COMPLETED","ratings",Map.of(criterion,Map.of("score",80,"evidence","Synthetic evidence")),"note","Synthetic rubric"),200);
        var after=call(get(base),null,null,200);
        assertThat(after.path("manifestHash")).isEqualTo(v.path("manifestHash"));assertThat(after.path("spec")).isEqualTo(v.path("spec"));
        assertThat(call(get("/api/v1/submissions/"+a.path("id").asText()),null,null,200).path("contentHash")).isEqualTo(a.path("contentHash"));
    }
    @Test void statusExplainsMissingUnsupportedAndSeparatedSourcesAndHiddenArtifactsCannotBeVoted()throws Exception {
        String admin=user(true),owner=user(false),voter=user(false);var v=version(admin,"TEXT");String base="/api/v1/versions/"+v.path("id").asText();
        assertThat(call(get(base+"/comparison-status"),null,null,200).path("code").asText()).isEqualTo("INSUFFICIENT_COMPARABLE_SUBMISSIONS");
        var a=submission(owner,v);var b=submission(owner,v);
        db.jdbc.update("update submissions set provenance='PLATFORM_CONTROLLED' where id=?",b.path("id").asText());
        assertThat(call(get(base+"/comparison-status"),voter,null,200).path("code").asText()).isEqualTo("NO_COMPATIBLE_PAIRS");
        db.jdbc.update("update submissions set provenance='SELF_REPORTED' where id=?",b.path("id").asText());
        var p=call(post(base+"/pairs"),voter,null,200);
        db.jdbc.update("update submissions set status='HIDDEN' where id=?",a.path("id").asText());
        call(post("/api/v1/pairs/"+p.path("id").asText()+"/vote"),voter,Map.of("choice","LEFT"),404);
        call(get("/api/v1/pairs/"+p.path("id").asText()),voter,null,404);
        var files=version(admin,"FILES");String filesBase="/api/v1/versions/"+files.path("id").asText();
        assertThat(call(get(filesBase+"/comparison-status"),voter,null,200).path("supported").asBoolean()).isFalse();
        assertThat(call(post(filesBase+"/pairs"),voter,null,409).path("code").asText()).isEqualTo("UNSUPPORTED_COMPARISON");
    }
}
