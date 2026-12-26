package io.openbenchhub;

import com.fasterxml.jackson.databind.*;
import io.openbenchhub.auth.*;
import io.openbenchhub.common.*;
import io.openbenchhub.storage.*;
import jakarta.servlet.http.Cookie;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

@SpringBootTest @AutoConfigureMockMvc @ActiveProfiles("test")
class UsabilityIntegrationTest {
    @Autowired MockMvc mvc;@Autowired ObjectMapper mapper;@Autowired Db db;@Autowired AuthService auth;@Autowired AssetService assets;@Autowired LocalStorage storage;
    private JsonNode call(MockHttpServletRequestBuilder req,String bearer,Object body,int status)throws Exception{
        req.with(r->{r.setRemoteAddr("usability-test-"+UUID.randomUUID());return r;});if(bearer!=null)req.header("Authorization","Bearer "+bearer);if(body!=null)req.contentType("application/json").content(mapper.writeValueAsBytes(body));
        var res=mvc.perform(req).andReturn().getResponse();String value=res.getContentAsString(StandardCharsets.UTF_8);assertThat(res.getStatus()).as(value).isEqualTo(status);return value.stripLeading().startsWith("{")?mapper.readTree(value):mapper.createObjectNode();
    }
    private AuthService.Session user(){return auth.register("polish_"+UUID.randomUUID().toString().replace("-",""),"abcdef","隔离验收用户");}
    @Test void browserCookiePersistsButCsrfAndExplicitBadBearerAreRejectedAndLogoutRevokes()throws Exception{
        var u=user();var login=post("/api/v1/auth/browser/login").header("Origin","http://localhost:5173").header("X-OBH-Browser","1").contentType("application/json").content(mapper.writeValueAsBytes(Map.of("login",u.user().login(),"password","abcdef")));
        var res=mvc.perform(login).andReturn().getResponse();assertThat(res.getStatus()).isEqualTo(200);assertThat(res.getHeader("Set-Cookie")).contains("HttpOnly","SameSite=Lax","Path=/","Max-Age=604800").doesNotContain("Domain=");
        assertThat(res.getContentAsString()).doesNotContain("accessToken");Cookie cookie=res.getCookie("obh_session");assertThat(cookie).isNotNull();
        call(get("/api/v1/auth/browser/session").cookie(cookie),null,null,200);
        for(String origin:List.of("https://evil.example","http://localhost:18081"))call(post("/api/v1/auth/logout-all").cookie(cookie).header("Origin",origin).header("X-OBH-Browser","1"),null,null,403);
        call(post("/api/v1/auth/logout-all").cookie(cookie).header("Origin","http://localhost:5173"),null,null,403);
        call(get("/api/v1/auth/browser/session").cookie(cookie),"invalid",null,401);
        call(post("/api/v1/auth/browser/logout").cookie(cookie).header("Origin","http://localhost:5173").header("X-OBH-Browser","1"),null,null,204);
        call(get("/api/v1/auth/browser/session").cookie(cookie),null,null,401);
        call(get("/api/v1/catalog").cookie(cookie),null,null,200);
        call(get("/api/v1/auth/me"),u.accessToken(),null,200);
        call(post("/api/v1/auth/browser/login"),null,Map.of("login",u.user().login(),"password","abcdef"),403);
    }
    @Test void passwordChangeRevokesBrowserAndBearerAndCreatesPrivateNotification()throws Exception{
        var u=user();var other=user();var browser=auth.browserLogin(u.user().login(),"abcdef");
        call(post("/api/v1/auth/change-password"),u.accessToken(),Map.of("currentPassword","abcdef","newPassword","uvwxyz"),200);
        assertThat(auth.authenticate(browser.accessToken())).isNull();assertThat(auth.authenticate(u.accessToken())).isNull();
        var fresh=auth.login(u.user().login(),"uvwxyz");var notices=call(get("/api/v1/notifications"),fresh.accessToken(),null,200);
        var passwordNotices=new ArrayList<JsonNode>();notices.path("items").forEach(n->{if(n.path("title").asText().equals("密码已修改"))passwordNotices.add(n);});
        assertThat(passwordNotices).hasSize(1);String id=passwordNotices.getFirst().path("id").asText();assertThat(id).isNotBlank();
        assertThat(passwordNotices.getFirst().path("readAt").isNull()).isTrue();
        int unread=call(get("/api/v1/notifications/unread-count"),fresh.accessToken(),null,200).path("count").asInt();
        call(post("/api/v1/notifications/"+id+"/read"),other.accessToken(),null,404);
        call(post("/api/v1/notifications/"+id+"/read"),fresh.accessToken(),null,200);
        assertThat(call(get("/api/v1/notifications/unread-count"),fresh.accessToken(),null,200).path("count").asInt()).isEqualTo(unread-1);
        call(post("/api/v1/notifications/"+id+"/read"),fresh.accessToken(),null,200);
        assertThat(call(get("/api/v1/notifications/unread-count"),fresh.accessToken(),null,200).path("count").asInt()).isEqualTo(unread-1);
        assertThat(call(get("/api/v1/auth/recovery/capabilities"),null,null,200).path("enabled").asBoolean()).isFalse();
    }
    private String upload(AuthService.Session u,String filename,String text)throws Exception{return call(multipart("/api/v1/assets").file(new MockMultipartFile("file",filename,"text/html",text.getBytes(StandardCharsets.UTF_8))).param("purpose","RESOURCE"),u.accessToken(),null,201).path("id").asText();}
    @Test void chineseFilenameStorageAccountingAndReferencedDeletionProtection()throws Exception{
        var u=user();String id=upload(u,"中文 演示.HTML","<h1>隔离测试</h1>");
        var usage=call(get("/api/v1/assets/usage"),u.accessToken(),null,200);assertThat(usage.path("usedBytes").asLong()).isEqualTo("<h1>隔离测试</h1>".getBytes(StandardCharsets.UTF_8).length*2L);
        call(delete("/api/v1/assets/"+id),u.accessToken(),null,409);db.jdbc.update("update assets set created_at=date_sub(utc_timestamp(),interval 2 hour) where id=?",id);
        var v=call(post("/api/v1/benchmarks"),u.accessToken(),Map.of("spec",Map.of("title","存储引用隔离测试","category","WRITING","prompt","Write a test.","resourceIds",List.of(id))),201);
        call(delete("/api/v1/assets/"+id),u.accessToken(),null,409);
        assertThat(call(get("/api/v1/assets/manage"),u.accessToken(),null,200).at("/items/0/referenced").asBoolean()).isTrue();
        var other=user();call(delete("/api/v1/assets/"+id),other.accessToken(),null,404);
        String unused=upload(u,"可清理.txt","test");db.jdbc.update("update assets set created_at=date_sub(utc_timestamp(),interval 2 hour) where id=?",unused);
        call(delete("/api/v1/assets/"+unused),u.accessToken(),null,204);assets.cleanupDeleted();assertThat(db.jdbc.queryForObject("select count(*) from asset_cleanup where asset_id=?",Integer.class,unused)).isZero();
        for(String bad:List.of("../路径.html","x\\bad.html","bad\u202Etxt.html"))call(multipart("/api/v1/assets").file(new MockMultipartFile("file",bad,"text/html",new byte[]{1})).param("purpose","RESOURCE"),u.accessToken(),null,400);
        call(get("/api/v1/assets/manage").param("size","101"),u.accessToken(),null,400);
    }
    @Test void storageQuotaRejectsWithoutLeavingFilesOrRowsAndWorkbenchNeedsAdmin()throws Exception{
        var u=user();String first=upload(u,"quota.txt","abc");db.jdbc.update("update assets set storage_bytes=? where id=?",assets.usage(new Actor(u.user().id(),u.user().login(),"USER")).limitBytes(),first);
        call(multipart("/api/v1/assets").file(new MockMultipartFile("file","quota2.txt","text/plain",new byte[]{1})).param("purpose","RESOURCE"),u.accessToken(),null,409);
        assertThat(db.jdbc.queryForObject("select count(*) from assets where owner_id=?",Integer.class,u.user().id())).isEqualTo(1);
        call(get("/api/v1/admin/workbench"),u.accessToken(),null,403);db.jdbc.update("update user_accounts set role='ADMIN' where id=?",u.user().id());
        var board=call(get("/api/v1/admin/workbench"),u.accessToken(),null,200);assertThat(board.has("pendingModels")).isTrue();assertThat(board.path("items").size()).isLessThanOrEqualTo(20);
    }
}
