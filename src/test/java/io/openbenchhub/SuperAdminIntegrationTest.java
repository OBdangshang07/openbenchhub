package io.openbenchhub;

import com.fasterxml.jackson.databind.*;
import io.openbenchhub.auth.*;
import io.openbenchhub.common.Db;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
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
class SuperAdminIntegrationTest {
    @Autowired MockMvc mvc; @Autowired ObjectMapper mapper; @Autowired Db db; @Autowired AuthService auth;
    private record User(String id,String token,String login) {}
    private JsonNode call(MockHttpServletRequestBuilder request,String token,Object body,int expected)throws Exception {
        if(token!=null) request.header("Authorization","Bearer "+token);
        request.with(r->{r.setRemoteAddr("super-admin-test-"+UUID.randomUUID());return r;});
        if(body!=null) request.contentType("application/json").content(mapper.writeValueAsBytes(body));
        var response=mvc.perform(request).andReturn().getResponse();String text=response.getContentAsString(StandardCharsets.UTF_8);
        assertThat(response.getStatus()).as(text).isEqualTo(expected);return text.isBlank()?mapper.createObjectNode():mapper.readTree(text);
    }
    private User user(String role)throws Exception {
        String login="roles_"+UUID.randomUUID().toString().replace("-","");
        var s=call(post("/api/v1/auth/register"),null,Map.of("login",login,"password","abcdef","displayName","隔离权限测试"),201);
        assertThat(s.at("/user/role").asText()).isEqualTo("USER");
        var u=new User(s.at("/user/id").asText(),s.path("accessToken").asText(),login);
        db.jdbc.update("update user_accounts set role=? where id=?",role,u.id);return u;
    }
    private Map<String,String> input(String role,String expected){return Map.of("role",role,"expectedRole",expected,"note","隔离测试原因");}
    private String url(User u){return "/api/v1/admin/users/"+u.id+"/role";}
    private String login(User u)throws Exception{return call(post("/api/v1/auth/login"),null,Map.of("login",u.login,"password","abcdef"),200).path("accessToken").asText();}
    private String agent(User u)throws Exception {
        var scopes=Set.of("benchmarks:write");
        var d=call(post("/api/v1/agent/device"),null,Map.of("clientName","Super admin isolation test","scopes",scopes,"tokenHours",1),201);
        call(post("/api/v1/agent/device/decision"),u.token,Map.of("userCode",d.path("userCode").asText(),"approve",true,"scopes",scopes),200);
        return call(post("/api/v1/agent/device/token"),null,Map.of("deviceCode",d.path("deviceCode").asText()),200).path("accessToken").asText();
    }
    @Test void onlyInteractiveSuperAdministratorCanManageRoles()throws Exception {
        var root=user("SUPER_ADMIN");var admin=user("ADMIN");var normal=user("USER");
        call(get("/api/v1/admin/content/summary"),root.token,null,200);
        call(get("/api/v1/admin/users"),admin.token,null,200);
        call(post(url(normal)),null,input("ADMIN","USER"),401);
        call(post(url(normal)),normal.token,input("ADMIN","USER"),403);
        call(post(url(normal)),admin.token,input("ADMIN","USER"),403);
        call(post(url(normal)),agent(root),input("ADMIN","USER"),403);
        assertThat(new Actor(root.id,root.login,"SUPER_ADMIN",Set.of("benchmarks:write"),"grant").admin()).isFalse();
    }
    @Test void promotionAndRevocationInvalidateAllSessionsAndAgentsAndAuditOnce()throws Exception {
        var root=user("SUPER_ADMIN");var target=user("USER");String oldAgent=agent(target),secondSession=login(target);
        call(post(url(target)),root.token,input("ADMIN","USER"),200);
        call(post(url(target)),root.token,input("ADMIN","USER"),200);
        for(String token:List.of(target.token,secondSession,oldAgent))call(get("/api/v1/auth/me"),token,null,401);
        String adminToken=login(target);call(get("/api/v1/admin/users"),adminToken,null,200);
        call(post(url(target)),root.token,input("USER","ADMIN"),200);
        call(post(url(target)),root.token,input("USER","ADMIN"),200);
        call(get("/api/v1/admin/users"),adminToken,null,401);
        call(get("/api/v1/admin/users"),login(target),null,403);
        var events=db.jdbc.queryForList("select action,note,actor_id from audit_events where subject_id=? and action in ('ADMIN_APPOINTED','ADMIN_REVOKED')",target.id);
        assertThat(events).hasSize(2).allSatisfy(e->{assertThat(e.get("note")).isEqualTo("隔离测试原因");assertThat(e.get("actor_id")).isEqualTo(root.id);});
    }
    @Test void protectedAccountsDisabledUsersAndInvalidRequestsCannotBeElevated()throws Exception {
        call(post("/api/v1/auth/register"),null,Map.of("login","escalate_"+UUID.randomUUID().toString().replace("-",""),"password","abcdef","role","SUPER_ADMIN"),400);
        var root=user("SUPER_ADMIN");var otherRoot=user("SUPER_ADMIN");var normal=user("USER");var admin=user("ADMIN");
        for(var u:List.of(root,otherRoot)){
            call(post(url(u)),root.token,input("USER","ADMIN"),400);
            call(post("/api/v1/admin/users/"+u.id+"/disable"),root.token,Map.of("disabled",true,"note","test"),400);
            call(post("/api/v1/admin/users/"+u.id+"/disable"),admin.token,Map.of("disabled",true,"note","test"),400);
        }
        call(post(url(normal)),root.token,input("SUPER_ADMIN","USER"),400);
        call(post(url(normal)),root.token,Map.of("role","ADMIN","expectedRole","USER","note","  "),400);
        call(post(url(normal)),root.token,input("ADMIN","ADMIN"),409);
        call(post("/api/v1/admin/users/"+UUID.randomUUID()+"/role"),root.token,input("ADMIN","USER"),404);
        call(post("/api/v1/admin/users/"+normal.id+"/disable"),admin.token,Map.of("disabled",true,"note","test"),200);
        call(post(url(normal)),root.token,input("ADMIN","USER"),400);
    }
    @Test void bootstrapCreatesOwnerButDoesNotElevateExistingAccountsOrUndoDemotions()throws Exception {
        String login="owner_"+UUID.randomUUID().toString().replace("-","");
        auth.bootstrap(login,"abcdef");auth.bootstrap(login,"abcdef");
        var row=db.one("select id,role from user_accounts where login=?",login);
        assertThat(row.get("role")).isEqualTo("SUPER_ADMIN");
        assertThat(db.jdbc.queryForObject("select count(*) from audit_events where subject_id=? and action='SUPER_ADMIN_BOOTSTRAPPED'",Integer.class,row.get("id"))).isEqualTo(1);
        for(String role:List.of("USER","ADMIN")){
            var u=user(role);auth.bootstrap(u.login,"abcdef");
            assertThat(db.one("select role from user_accounts where id=?",u.id).get("role")).isEqualTo(role);
        }
    }
    @Test void userSearchIsBoundedLiteralAndMatchesChineseNames()throws Exception {
        var root=user("SUPER_ADMIN");var u=user("USER");String name="中文_%!"+UUID.randomUUID();
        db.jdbc.update("update user_accounts set display_name=? where id=?",name,u.id);
        for(String q:List.of(u.id,u.login,name))assertThat(call(get("/api/v1/admin/users").param("q",q),root.token,null,200).path("totalElements").asInt()).isEqualTo(1);
        for(var param:Map.of("page","-1","size","101","q","x".repeat(101)).entrySet())call(get("/api/v1/admin/users").param(param.getKey(),param.getValue()),root.token,null,400);
    }
    @Test void concurrentRepeatedAppointmentProducesSingleAuditAndPreservesOwner()throws Exception {
        var root=user("SUPER_ADMIN");var target=user("USER");var start=new CountDownLatch(1);
        try(var pool=Executors.newFixedThreadPool(2)){
            List<Future<?>> tasks=new ArrayList<>();
            for(int i=0;i<2;i++) tasks.add(pool.submit(()->{start.await();call(post(url(target)),root.token,input("ADMIN","USER"),200);return null;}));
            start.countDown();for(var task:tasks)task.get(15,TimeUnit.SECONDS);
        }
        assertThat(db.jdbc.queryForObject("select count(*) from audit_events where subject_id=? and action='ADMIN_APPOINTED'",Integer.class,target.id)).isEqualTo(1);
        assertThat(db.one("select role from user_accounts where id=?",root.id).get("role")).isEqualTo("SUPER_ADMIN");
    }
}
