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

@SpringBootTest @AutoConfigureMockMvc @ActiveProfiles("test")
class AdminContentIntegrationTest {
    @Autowired MockMvc mvc; @Autowired ObjectMapper mapper; @Autowired Db db;
    private JsonNode call(MockHttpServletRequestBuilder request,String token,Object body,int expected)throws Exception {
        if(token!=null)request.header("Authorization","Bearer "+token);
        request.with(r->{r.setRemoteAddr("admin-content-test-"+UUID.randomUUID());return r;});
        if(body!=null)request.contentType("application/json").content(mapper.writeValueAsBytes(body));
        var response=mvc.perform(request).andReturn().getResponse();String text=response.getContentAsString(StandardCharsets.UTF_8);
        assertThat(response.getStatus()).as(text).isEqualTo(expected);return text.isBlank()?mapper.createObjectNode():mapper.readTree(text);
    }
    private String user(boolean admin)throws Exception {var s=call(post("/api/v1/auth/register"),null,Map.of("login","admincheck_"+UUID.randomUUID().toString().replace("-",""),"password","abcdef","displayName","内容管理隔离用户"),201);if(admin)db.jdbc.update("update user_accounts set role='ADMIN' where id=?",s.at("/user/id").asText());return s.path("accessToken").asText();}
    private JsonNode draft(String owner,String title)throws Exception{return call(post("/api/v1/benchmarks"),owner,Map.of("spec",Map.of("title",title,"category","WRITING","prompt","合成审核测试提示词")),201);}
    private JsonNode publish(String admin,JsonNode draft)throws Exception {String id=draft.path("id").asText();call(post("/api/v1/versions/"+id+"/request-review"),admin,null,200);return call(post("/api/v1/admin/versions/"+id+"/review"),admin,Map.of("approve",true),200);}
    private JsonNode artifact(String owner,JsonNode v,boolean seal)throws Exception {
        var s=call(post("/api/v1/versions/"+v.path("id").asText()+"/submissions").header("Idempotency-Key","content-"+UUID.randomUUID()),owner,Map.of("manifestHash",v.path("manifestHash").asText(),"run",Map.of("model","管理测试模型 "+UUID.randomUUID()),"textContent","合成作品内容"),201);
        return seal?call(post("/api/v1/submissions/"+s.path("id").asText()+"/seal"),owner,null,200):s;
    }
    @Test void privateReviewListSupportsSearchStatusPagingAndActualDraftInspection()throws Exception {
        String admin=user(true),outsider=user(false),title="admin-test-%_"+UUID.randomUUID();var v=draft(admin,title);String id=v.path("id").asText();
        for(String path:List.of("/api/v1/admin/content/summary","/api/v1/admin/content/versions","/api/v1/admin/content/submissions","/api/v1/admin/content/versions/"+id)){
            call(get(path),null,null,401);call(get(path),outsider,null,403);
        }
        var list=call(get("/api/v1/admin/content/versions").param("q",title).param("status","DRAFT").param("size","1"),admin,null,200);
        assertThat(list.path("totalElements").asInt()).isEqualTo(1);assertThat(list.at("/items/0/id").asText()).isEqualTo(id);
        assertThat(list.at("/items/0/graderStatus").asText()).isEqualTo("NOT_REQUIRED");
        var detail=call(get("/api/v1/admin/content/versions/"+id),admin,null,200);
        assertThat(detail.at("/version/spec/prompt").asText()).isEqualTo("合成审核测试提示词");
        call(get("/api/v1/versions/"+id),null,null,404);
        call(post("/api/v1/versions/"+id+"/request-review"),admin,null,200);
        assertThat(call(get("/api/v1/admin/content/versions").param("q",title).param("status","DRAFT"),admin,null,200).path("totalElements").asInt()).isZero();
        assertThat(call(get("/api/v1/admin/content/versions").param("q",title).param("status","IN_REVIEW"),admin,null,200).path("totalElements").asInt()).isEqualTo(1);
        for(var param:Map.of("status","INVALID","page","-1","size","101","q","x".repeat(101)).entrySet())call(get("/api/v1/admin/content/versions").param(param.getKey(),param.getValue()),admin,null,400);
        call(get("/api/v1/admin/content/submissions").param("status","INVALID"),admin,null,400);
    }
    @Test void hideAndRestoreKeepSealedContentAndPrivateNotesWhileRecordingEachTransitionOnce()throws Exception {
        String admin=user(true),owner=user(false);var v=publish(admin,draft(admin,"恢复测试 "+UUID.randomUUID()));var s=artifact(owner,v,true);String id=s.path("id").asText(),url="/api/v1/admin/submissions/"+id;
        var original=db.one("select content_hash,run_config_json,sealed_at from submissions where id=?",id);
        call(post(url+"/hide"),owner,Map.of("note","forbidden"),403);
        call(post(url+"/hide"),admin,Map.of("note",""),400);
        call(post(url+"/hide"),admin,Map.of("note","私有隐藏原因"),204);
        call(post(url+"/hide"),admin,Map.of("note","重试"),204);
        call(get("/api/v1/submissions/"+id),null,null,404);
        call(get("/api/v1/admin/content/submissions/"+id),owner,null,403);
        var hidden=call(get("/api/v1/admin/content/submissions/"+id),admin,null,200);
        assertThat(hidden.path("moderationNote").asText()).isEqualTo("私有隐藏原因");
        assertThat(hidden.at("/submission/textContent").asText()).isEqualTo("合成作品内容");
        var list=call(get("/api/v1/admin/content/submissions").param("versionId",v.path("id").asText()).param("status","HIDDEN"),admin,null,200);
        assertThat(list.path("totalElements").asInt()).isEqualTo(1);
        call(post(url+"/restore"),owner,Map.of("note","forbidden"),403);
        call(post(url+"/restore"),admin,Map.of("note","误隐藏已复核"),204);
        call(post(url+"/restore"),admin,Map.of("note","重试"),204);
        var visible=call(get("/api/v1/submissions/"+id),null,null,200);
        assertThat(visible.toString()).doesNotContain("私有隐藏原因","误隐藏已复核");
        assertThat(db.one("select content_hash,run_config_json,sealed_at from submissions where id=?",id)).isEqualTo(original);
        assertThat(db.jdbc.queryForObject("select count(*) from audit_events where subject_id=? and action in ('SUBMISSION_HIDDEN','SUBMISSION_RESTORED')",Integer.class,id)).isEqualTo(2);
        call(post(url+"/hide"),admin,Map.of("note","再次隐藏"),204);
        call(post("/api/v1/admin/versions/"+v.path("id").asText()+"/withdraw"),admin,Map.of("note","下架父基准"),204);
        call(post(url+"/restore"),admin,Map.of("note","父基准不可用"),404);
        assertThat(call(get("/api/v1/admin/content/submissions/"+id),admin,null,200).at("/submission/status").asText()).isEqualTo("HIDDEN");
    }
    @Test void moderationCannotPublishDraftOrLegacyUnsealedHiddenArtifact()throws Exception {
        String admin=user(true);var v=publish(admin,draft(admin,"草稿保护 "+UUID.randomUUID()));var s=artifact(admin,v,false);String id=s.path("id").asText(),base="/api/v1/admin/submissions/"+id;
        call(post(base+"/hide"),admin,Map.of("note","草稿不能隐藏"),409);
        call(post(base+"/restore"),admin,Map.of("note","草稿不能恢复公开"),409);
        db.jdbc.update("update submissions set status='HIDDEN' where id=?",id);
        call(post(base+"/restore"),admin,Map.of("note","历史未封存记录也不能公开"),409);
        call(get("/api/v1/submissions/"+id),null,null,404);
    }
}
