package io.openbenchhub;

import com.fasterxml.jackson.databind.*;
import io.openbenchhub.auth.Actor;
import io.openbenchhub.common.*;
import io.openbenchhub.community.*;
import jakarta.servlet.http.Cookie;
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
class EngagementReleaseIntegrationTest {
    @Autowired MockMvc mvc;@Autowired ObjectMapper mapper;@Autowired Db db;
    @Autowired EngagementService engagement;@Autowired ReleaseService releases;
    private org.springframework.mock.web.MockHttpServletResponse call(MockHttpServletRequestBuilder r,String token,Object body,int status)throws Exception {
        if(token!=null)r.header("Authorization","Bearer "+token);
        r.with(q->{q.setRemoteAddr("activity-test-"+UUID.randomUUID());return q;});
        if(body!=null)r.contentType("application/json").content(mapper.writeValueAsBytes(body));
        var response=mvc.perform(r).andReturn().getResponse();
        assertThat(response.getStatus()).as(response.getContentAsString(StandardCharsets.UTF_8)).isEqualTo(status);return response;
    }
    private JsonNode json(MockHttpServletRequestBuilder r,String token,Object body,int status)throws Exception{return mapper.readTree(call(r,token,body,status).getContentAsByteArray());}
    private JsonNode user(boolean admin)throws Exception {
        var s=json(post("/api/v1/auth/register"),null,Map.of("login","er_"+UUID.randomUUID().toString().replace("-",""),"password","abcdef"),201);
        if(admin)db.jdbc.update("update user_accounts set role='ADMIN' where id=?",s.at("/user/id").asText());return s;
    }
    private JsonNode version(String token,String title,boolean publish)throws Exception {
        var v=json(post("/api/v1/benchmarks"),token,Map.of("spec",Map.of("title",title,"category","WRITING","prompt","Synthetic isolated activity fixture")),201);
        if(!publish)return v;
        call(post("/api/v1/versions/"+v.path("id").asText()+"/request-review"),token,null,200);
        return json(post("/api/v1/admin/versions/"+v.path("id").asText()+"/review"),token,Map.of("approve",true),200);
    }
    private String endpoint(JsonNode v){return "/api/v1/engagement/BENCHMARK/"+v.path("benchmarkId").asText();}
    @Test void viewsOnlyCountDetailEntryAndDeduplicateAndAnonymousRequiresOrigin()throws Exception {
        String token=user(true).path("accessToken").asText();var v=version(token,"Synthetic activity view "+UUID.randomUUID(),true);String path=endpoint(v);
        assertThat(json(get(path),null,null,200).path("views").asLong()).isZero();
        call(post(path+"/view"),null,null,403);
        var res=call(post(path+"/view").header("Origin","http://localhost:5173").header("X-OBH-Browser","1"),null,null,200);
        String cookie=res.getHeader("Set-Cookie");assertThat(cookie).contains("HttpOnly","SameSite=Lax");
        String value=cookie.split(";",2)[0].substring("obh_viewer=".length());
        var again=json(post(path+"/view").cookie(new Cookie("obh_viewer",value)).header("Origin","http://localhost:5173").header("X-OBH-Browser","1"),null,null,200);
        assertThat(again.path("views").asLong()).isEqualTo(1);
        assertThat(json(post(path+"/view"),token,null,200).path("views").asLong()).isEqualTo(2);
        assertThat(json(post(path+"/view"),token,null,200).path("views").asLong()).isEqualTo(2);
        assertThat(json(get(path),null,null,200).path("views").asLong()).isEqualTo(2);
        call(post(path+"/view").header("Origin","https://hostile.example").header("X-OBH-Browser","1"),null,null,403);
        call(put(path+"/like"),null,null,401);
    }
    @Test void likesAreIdempotentPerAccountAndConcurrencyDoesNotInflateCounters()throws Exception {
        var u=user(true);String token=u.path("accessToken").asText();var v=version(token,"Synthetic activity likes "+UUID.randomUUID(),true);String path=endpoint(v);
        assertThat(json(put(path+"/like"),token,null,200).path("likes").asLong()).isEqualTo(1);
        assertThat(json(put(path+"/like"),token,null,200).path("likes").asLong()).isEqualTo(1);
        assertThat(json(get(path),token,null,200).path("likedByMe").asBoolean()).isTrue();
        assertThat(json(get(path),null,null,200).path("likedByMe").asBoolean()).isFalse();
        var actor=new Actor(u.at("/user/id").asText(),"fixture","ADMIN");
        try(var pool=Executors.newFixedThreadPool(8)) {
            var tasks=new ArrayList<Callable<Void>>();
            for(int i=0;i<16;i++)tasks.add(()->{engagement.like(EngagementService.TargetType.BENCHMARK,v.path("benchmarkId").asText(),actor,true);engagement.view(EngagementService.TargetType.BENCHMARK,v.path("benchmarkId").asText(),Json.hash("same viewer"),actor);return null;});
            for(var future:pool.invokeAll(tasks))future.get();
        }
        var stats=json(get(path),token,null,200);assertThat(stats.path("likes").asLong()).isEqualTo(1);assertThat(stats.path("views").asLong()).isEqualTo(1);
        assertThat(json(delete(path+"/like"),token,null,200).path("likes").asLong()).isZero();
        assertThat(json(delete(path+"/like"),token,null,200).path("likes").asLong()).isZero();
    }
    @Test void privateAndHiddenTargetsAreNeverCountedAndSuiteVersionsShareActivity()throws Exception {
        var u=user(true);String token=u.path("accessToken").asText();var draft=version(token,"Synthetic private activity",false);
        call(get(endpoint(draft)),token,null,404);call(post(endpoint(draft)+"/view"),token,null,404);call(put(endpoint(draft)+"/like"),token,null,404);
        var v=version(token,"Synthetic published activity",true);
        var d=json(post("/api/v1/versions/"+v.path("id").asText()+"/submissions").header("Idempotency-Key",UUID.randomUUID()),token,Map.of("manifestHash",v.path("manifestHash").asText(),"run",Map.of("model","Synthetic engagement model"),"textContent","Synthetic text"),201);
        String path="/api/v1/engagement/SUBMISSION/"+d.path("id").asText();call(get(path),token,null,404);call(put(path+"/like"),token,null,404);
        call(post("/api/v1/submissions/"+d.path("id").asText()+"/seal"),token,null,200);
        assertThat(json(put(path+"/like"),token,null,200).path("likes").asLong()).isEqualTo(1);
        db.jdbc.update("update submissions set status='HIDDEN' where id=?",d.path("id").asText());call(get(path),token,null,404);call(post(path+"/view"),token,null,404);
        String slug="fixture-suite-"+UUID.randomUUID();String first=null;
        for(String number:List.of("1.0.0","1.1.0")) {
            var suite=json(post("/api/v1/suites"),token,Map.of("slug",slug,"number",number,"title","Synthetic activity suite","members",List.of(Map.of("versionId",v.path("id").asText(),"weight",1)),"minimumRuns",3),200);
            String id=suite.path("id").asText();call(get("/api/v1/engagement/SUITE/"+id),token,null,404);
            call(post("/api/v1/suites/"+id+"/request-review"),token,null,200);
            call(post("/api/v1/admin/suites/"+id+"/review"),token,Map.of("approve",true,"note","Synthetic approval"),200);
            var result=json(put("/api/v1/engagement/SUITE/"+id+"/like"),token,null,200);assertThat(result.path("likes").asLong()).isEqualTo(1);first=id;
        }
        db.jdbc.update("update benchmarks set active=false where id=?",v.path("benchmarkId").asText());call(get(endpoint(v)),token,null,404);
    }
    @Test void homePopularityIncludesBookmarksAndKeepsLatestVersionAndFilters()throws Exception {
        String token=user(true).path("accessToken").asText(),prefix="SyntheticPopularity"+UUID.randomUUID();
        var a=version(token,prefix+" older",true);var b=version(token,prefix+" newer",true);
        call(put("/api/v1/benchmarks/"+a.path("slug").asText()+"/bookmark"),token,null,204);
        call(put(endpoint(b)+"/like"),token,null,200);
        var list=json(get("/api/v1/benchmarks").param("q",prefix).param("sort","POPULAR").param("category","WRITING"),null,null,200);
        assertThat(list.at("/items/0/benchmarkId").asText()).isEqualTo(a.path("benchmarkId").asText());
        assertThat(list.at("/items/0/popularityScore").asLong()).isEqualTo(10);assertThat(list.at("/items/1/popularityScore").asLong()).isEqualTo(5);
        assertThat(json(get("/api/v1/benchmarks").param("q",prefix),null,null,200).at("/items/0/benchmarkId").asText()).isEqualTo(b.path("benchmarkId").asText());
        var newer=json(post("/api/v1/benchmarks/"+a.path("slug").asText()+"/versions"),token,Map.of("number","1.1.0","spec",a.path("spec")),201);
        call(post("/api/v1/versions/"+newer.path("id").asText()+"/request-review"),token,null,200);call(post("/api/v1/admin/versions/"+newer.path("id").asText()+"/review"),token,Map.of("approve",true),200);
        var updated=json(get("/api/v1/benchmarks").param("q",prefix).param("sort","POPULAR"),null,null,200);assertThat(updated.path("items").size()).isEqualTo(2);assertThat(updated.at("/items/0/number").asText()).isEqualTo("1.1.0");
        call(get("/api/v1/benchmarks").param("sort","unsupported"),null,null,400);
    }
    @Test void releasesDeliverOnceSurviveRestartAndWelcomeNewAccounts()throws Exception {
        var user=user(false);String uid=user.at("/user/id").asText();String version="9.9."+(Math.abs(UUID.randomUUID().getLeastSignificantBits())%100000000);
        var manifest=new ReleaseService.Manifest(version,"Synthetic release","Synthetic isolated release notice",List.of("Synthetic change"));
        releases.activate(manifest);releases.activate(manifest);releases.deliver(version);
        assertThat(db.jdbc.queryForObject("select count(*) from notifications where user_id=? and release_version=?",Integer.class,uid,version)).isEqualTo(1);
        var publicRelease=json(get("/api/v1/releases/"+version),null,null,200);assertThat(publicRelease.path("changes").get(0).asText()).isEqualTo("Synthetic change");
        assertThatThrownBy(()->releases.activate(new ReleaseService.Manifest(version,"Changed","Changed",List.of("Changed")))).isInstanceOf(ApiException.class);
        var newUser=user(false);assertThat(db.jdbc.queryForObject("select count(*) from notifications where user_id=? and release_version=?",Integer.class,newUser.at("/user/id").asText(),version)).isEqualTo(1);
        String notice=db.jdbc.queryForObject("select id from notifications where user_id=? and release_version=?",String.class,uid,version);
        call(post("/api/v1/notifications/"+notice+"/read"),newUser.path("accessToken").asText(),null,404);
        call(post("/api/v1/notifications/"+notice+"/read"),user.path("accessToken").asText(),null,200);
        var next=new ReleaseService.Manifest(version+"0","Synthetic next release","Next",List.of("Next"));releases.activate(next);
        assertThat(db.jdbc.queryForObject("select count(*) from notifications where user_id=? and release_version=?",Integer.class,uid,next.version())).isEqualTo(1);
        // Clean announcement fixtures so they do not affect unrelated notification tests.
        db.jdbc.update("delete from notifications where release_version in (?,?)",version,next.version());db.jdbc.update("delete from site_releases where version in (?,?)",version,next.version());
    }
}
