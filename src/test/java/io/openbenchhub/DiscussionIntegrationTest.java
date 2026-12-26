package io.openbenchhub;

import com.fasterxml.jackson.databind.*;
import io.openbenchhub.common.*;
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

/** Synthetic fixtures in the isolated real-MySQL test profile; never production content. */
@SpringBootTest @AutoConfigureMockMvc @ActiveProfiles("test")
class DiscussionIntegrationTest {
    @Autowired MockMvc mvc; @Autowired ObjectMapper mapper; @Autowired Db db;
    private record User(String token,String id,String login,String name) {}
    private JsonNode call(MockHttpServletRequestBuilder request,String token,Object body,int status)throws Exception {
        if(token!=null)request.header("Authorization","Bearer "+token);
        request.with(r->{r.setRemoteAddr("discussion-fixture-"+UUID.randomUUID());return r;});
        if(body!=null)request.contentType("application/json").content(mapper.writeValueAsBytes(body));
        var response=mvc.perform(request).andReturn().getResponse();
        String text=response.getContentAsString(StandardCharsets.UTF_8);
        assertThat(response.getStatus()).as(text).isEqualTo(status);
        if(status==200 && request.buildRequest(mvc.getDispatcherServlet().getServletContext()).getRequestURI().endsWith("/discussions"))
            assertThat(response.getHeader("Cache-Control")).isEqualTo("no-store");
        return text.isBlank()?mapper.createObjectNode():mapper.readTree(text);
    }
    private User user(String name,boolean admin)throws Exception {
        String login="discuss_"+UUID.randomUUID().toString().replace("-","");
        var s=call(post("/api/v1/auth/register"),null,Map.of("login",login,"password","abcdef","displayName",name),201);
        var u=new User(s.path("accessToken").asText(),s.at("/user/id").asText(),login,name);
        if(admin)db.jdbc.update("update user_accounts set role='ADMIN' where id=?",u.id());
        return u;
    }
    private Map<String,Object> spec() {
        return Map.of("title","讨论隔离测试 "+UUID.randomUUID(),"category","WRITING","prompt","写一段文字。","output",Map.of("kind","TEXT"));
    }
    private JsonNode publish(User owner,JsonNode v)throws Exception {
        String id=v.path("id").asText();
        call(post("/api/v1/versions/"+id+"/request-review"),owner.token(),null,200);
        return call(post("/api/v1/admin/versions/"+id+"/review"),owner.token(),Map.of("approve",true),200);
    }
    private JsonNode version(User owner)throws Exception {
        return publish(owner,call(post("/api/v1/benchmarks"),owner.token(),Map.of("spec",spec()),201));
    }
    private String path(JsonNode v){return "/api/v1/benchmarks/"+v.path("slug").asText()+"/discussions";}
    private JsonNode comment(User author,JsonNode v,Object body)throws Exception {
        return call(post(path(v)).header("Idempotency-Key","discuss-"+UUID.randomUUID()),author.token(),body,201);
    }
    private JsonNode artifact(User owner,JsonNode v)throws Exception {
        var draft=call(post("/api/v1/versions/"+v.path("id").asText()+"/submissions").header("Idempotency-Key","artifact-"+UUID.randomUUID()),owner.token(),
            Map.of("manifestHash",v.path("manifestHash").asText(),"run",Map.of("model","Synthetic discussion model "+UUID.randomUUID()),"textContent","Synthetic artifact "+UUID.randomUUID()),201);
        return call(post("/api/v1/submissions/"+draft.path("id").asText()+"/seal"),owner.token(),null,200);
    }
    @Test void publicAttributionTracksDisplayNamesWithoutChangingHashesOrBlindPayloads()throws Exception {
        var owner=user("基准作者中文名",true);var contributor=user("作品上传者中文名",false);var voter=user("评审中文名",false);
        var v=version(owner);var a=artifact(contributor,v);artifact(contributor,v);
        assertThat(v.path("uploaderDisplayName").asText()).isEqualTo(owner.name());
        assertThat(a.path("uploaderDisplayName").asText()).isEqualTo(contributor.name());
        call(put("/api/v1/auth/profile"),owner.token(),Map.of("displayName","改名后的基准作者"),200);
        call(put("/api/v1/auth/profile"),contributor.token(),Map.of("displayName","改名后的作品作者"),200);
        var after=call(get("/api/v1/versions/"+v.path("id").asText()),null,null,200);
        assertThat(after.path("uploaderDisplayName").asText()).isEqualTo("改名后的基准作者");
        assertThat(after.path("manifestHash")).isEqualTo(v.path("manifestHash"));assertThat(after.path("spec")).isEqualTo(v.path("spec"));
        var artifact=call(get("/api/v1/submissions/"+a.path("id").asText()),null,null,200);
        assertThat(artifact.path("uploaderDisplayName").asText()).isEqualTo("改名后的作品作者");
        assertThat(artifact.path("contentHash")).isEqualTo(a.path("contentHash"));
        var catalog=call(get("/api/v1/benchmarks").param("q",v.at("/spec/title").asText()),null,null,200);
        assertThat(catalog.at("/items/0/uploaderDisplayName").asText()).isEqualTo("改名后的基准作者");
        var pair=call(post("/api/v1/versions/"+v.path("id").asText()+"/pairs"),voter.token(),null,200);
        assertThat(pair.toString()).doesNotContain("uploaderDisplayName",contributor.name(),"改名后的作品作者",contributor.login(),contributor.id());
        assertThat(artifact.toString()).doesNotContain(contributor.login());
    }
    @Test void versionsShareDiscussionAndRepliesResolveCurrentDisplayNames()throws Exception {
        var owner=user("中文基准上传者",true);var other=user("讨论者中文",false);var v=version(owner);
        var first=comment(owner,v,Map.of("body","第一版的讨论","versionId",v.path("id").asText()));
        var second=publish(owner,call(post("/api/v1/benchmarks/"+v.path("slug").asText()+"/versions"),owner.token(),Map.of("number","1.1.0","spec",spec()),201));
        var reply=comment(other,second,Map.of("body","<script>alert(1)</script>\n纯文本回复","versionId",second.path("id").asText(),"replyToId",first.path("id").asText()));
        assertThat(first.path("benchmarkUploader").asBoolean()).isTrue();assertThat(reply.path("benchmarkUploader").asBoolean()).isFalse();
        assertThat(reply.path("versionNumber").asText()).isEqualTo("1.1.0");
        assertThat(reply.at("/reply/body").asText()).isEqualTo("第一版的讨论");
        call(put("/api/v1/auth/profile"),owner.token(),Map.of("displayName","基准作者的新显示名"),200);
        var page=call(get(path(v)),null,null,200);
        assertThat(page.path("totalElements").asInt()).isEqualTo(2);
        assertThat(page.toString()).contains("基准作者的新显示名").doesNotContain(owner.login(),other.login(),owner.id(),other.id());
        assertThat(page.path("items").findValues("canDelete")).allMatch(n->!n.asBoolean());
        assertThat(call(get(path(v)),other.token(),null,200).path("items").findValues("canDelete")).anyMatch(JsonNode::asBoolean);
        assertThat(call(get("/api/v1/versions/"+v.path("id").asText()),null,null,200).path("manifestHash")).isEqualTo(v.path("manifestHash"));
    }
    @Test void foreignVersionAndReplyAreRejectedAndHiddenBenchmarksHaveNoPublicForum()throws Exception {
        var owner=user("基准作者",true);var commenter=user("评论者",false);var a=version(owner);var b=version(owner);
        var foreign=comment(commenter,b,Map.of("body","另一个基准"));
        call(post(path(a)).header("Idempotency-Key","cross-"+UUID.randomUUID()),commenter.token(),Map.of("body","错误版本","versionId",b.path("id").asText()),404);
        call(post(path(a)).header("Idempotency-Key","cross-"+UUID.randomUUID()),commenter.token(),Map.of("body","错误回复","replyToId",foreign.path("id").asText()),404);
        var draft=call(post("/api/v1/benchmarks"),owner.token(),Map.of("spec",spec()),201);
        call(get(path(draft)),null,null,404);
        call(post(path(draft)).header("Idempotency-Key","draft-"+UUID.randomUUID()),owner.token(),Map.of("body","草稿不讨论"),404);
        call(post("/api/v1/admin/versions/"+a.path("id").asText()+"/withdraw"),owner.token(),Map.of("note","Synthetic withdrawal"),204);
        call(get(path(a)),null,null,404);
        call(post(path(a)).header("Idempotency-Key","hidden-"+UUID.randomUUID()),commenter.token(),Map.of("body","不可公开"),404);
        db.jdbc.update("update benchmarks set active=false where id=?",b.path("benchmarkId").asText());
        call(get(path(b)),null,null,404);
    }
    @Test void authorOrAdminCanDeleteAndNeitherBodyNorReplyQuoteLeaksAfterDeletion()throws Exception {
        var owner=user("管理者",true);var author=user("评论作者",false);var stranger=user("其他用户",false);var v=version(owner);
        String original="删除后不得出现在公开响应的正文";
        var c=comment(author,v,Map.of("body",original));
        var reply=comment(stranger,v,Map.of("body","保留的回复","replyToId",c.path("id").asText()));
        String deletePath="/api/v1/discussions/"+c.path("id").asText();
        call(delete(deletePath),null,null,401);call(delete(deletePath),stranger.token(),null,403);
        call(delete(deletePath),author.token(),null,204);call(delete(deletePath),author.token(),null,204);
        var page=call(get(path(v)),null,null,200);
        assertThat(page.toString()).doesNotContain(original).contains("保留的回复");
        assertThat(page.path("items").findValues("deleted")).anyMatch(JsonNode::asBoolean);
        call(post(path(v)).header("Idempotency-Key","deleted-"+UUID.randomUUID()),stranger.token(),Map.of("body","回复已删帖","replyToId",c.path("id").asText()),404);
        call(delete("/api/v1/discussions/"+reply.path("id").asText()),owner.token(),null,204);
        assertThat(call(get(path(v)),null,null,200).toString()).doesNotContain("保留的回复",original);
    }
    @Test void replayIsAtomicAndValidationAndRateLimitCannotCreateDuplicatePosts()throws Exception {
        var owner=user("作者",true);var commenter=user("参评用户",false);var v=version(owner);String key="replay-"+UUID.randomUUID();
        var body=Map.of("body"," 内容\r\n第二行 ");
        var first=call(post(path(v)).header("Idempotency-Key",key),commenter.token(),body,201);
        var replay=call(post(path(v)).header("Idempotency-Key",key),commenter.token(),body,201);
        assertThat(replay.path("id")).isEqualTo(first.path("id"));assertThat(replay.path("body").asText()).isEqualTo("内容\n第二行");
        call(post(path(v)).header("Idempotency-Key",key),commenter.token(),Map.of("body","换内容"),409);
        call(post(path(v)),commenter.token(),Map.of("body","缺少幂等键"),400);
        for(String text:List.of(" ","x".repeat(2001),"\u0000","\u202e"))
            call(post(path(v)).header("Idempotency-Key","invalid-"+UUID.randomUUID()),commenter.token(),Map.of("body",text),400);
        call(get(path(v)).param("size","0"),null,null,400);
        for(int n=1;n<20;n++)comment(commenter,v,Map.of("body","隔离限流测试 "+n));
        call(post(path(v)).header("Idempotency-Key","limited-"+UUID.randomUUID()),commenter.token(),Map.of("body","过量发送"),429);
        assertThat(call(post(path(v)).header("Idempotency-Key",key),commenter.token(),body,201).path("id")).isEqualTo(first.path("id"));
        assertThat(call(get(path(v)),null,null,200).path("totalElements").asInt()).isEqualTo(20);
        assertThat(db.jdbc.queryForObject("select count(*) from audit_events where action='DISCUSSION_POSTED' and subject_id=?",Integer.class,first.path("id").asText())).isEqualTo(1);
    }
    @Test void discussionRequiresHumanSessionAndExistingAgentGrantsCannotPostOrDelete()throws Exception {
        var owner=user("作者",true);var v=version(owner);var c=comment(owner,v,Map.of("body","人的讨论"));
        call(post(path(v)).header("Idempotency-Key","guest-"+UUID.randomUUID()),null,Map.of("body","游客不能发帖"),401);
        var scopes=Set.of("benchmarks:write","submissions:write","submissions:publish","suites:write");
        var d=call(post("/api/v1/agent/device"),null,Map.of("clientName","Discussion rejection fixture","scopes",scopes,"tokenHours",1),201);
        call(post("/api/v1/agent/device/decision"),owner.token(),Map.of("userCode",d.path("userCode").asText(),"approve",true,"scopes",scopes),200);
        String agent=call(post("/api/v1/agent/device/token"),null,Map.of("deviceCode",d.path("deviceCode").asText()),200).path("accessToken").asText();
        call(post(path(v)).header("Idempotency-Key","agent-"+UUID.randomUUID()),agent,Map.of("body","未授权代理评论"),403);
        call(delete("/api/v1/discussions/"+c.path("id").asText()),agent,null,403);
    }
}
