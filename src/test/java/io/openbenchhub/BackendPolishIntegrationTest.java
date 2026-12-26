package io.openbenchhub;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.openbenchhub.auth.AgentAuthorizationMaintenance;
import io.openbenchhub.common.Db;
import io.openbenchhub.common.Json;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** Synthetic records live only in the real-MySQL test profile. */
@SpringBootTest @AutoConfigureMockMvc @ActiveProfiles("test")
class BackendPolishIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired Db db;
    @Value("${app.cors-origins}") String origins;
    private static final AtomicInteger addresses=new AtomicInteger();
    private record User(String id,String token) {}
    private record Grant(String id,String token) {}

    private JsonNode call(MockHttpServletRequestBuilder request,String token,Object body,int status)throws Exception {
        if(token!=null)request.header("Authorization","Bearer "+token);
        request.with(r->{r.setRemoteAddr("polish-fixture-"+addresses.incrementAndGet());return r;});
        if(body!=null)request.contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsBytes(body));
        var response=mvc.perform(request).andReturn().getResponse();
        assertThat(response.getStatus()).as("HTTP status").isEqualTo(status);
        var text=response.getContentAsString(StandardCharsets.UTF_8);
        return text.isBlank()?mapper.createObjectNode():mapper.readTree(text);
    }
    private User user()throws Exception {
        var response=call(post("/api/v1/auth/register"),null,Map.of("login","polish_"+UUID.randomUUID().toString().replace("-",""),"password","synthetic-password-12345"),201);
        return new User(response.at("/user/id").asText(),response.path("accessToken").asText());
    }
    private Grant grant(User user,Instant created,Instant expires,boolean revoked) {
        String id=Db.id(),token="obh_agent_"+UUID.randomUUID().toString().replace("-","")+UUID.randomUUID().toString().replace("-","");
        db.jdbc.update("insert into agent_grants(id,owner_id,token_hash,client_name,scopes,created_at,expires_at,revoked_at) values (?,?,?,?,?,?,?,?)",
            id,user.id,Json.hash(token),"Synthetic pagination fixture","submissions:write",Timestamp.from(created),Timestamp.from(expires),revoked?Timestamp.from(created):null);
        return new Grant(id,token);
    }
    private String device(User user,Instant expiry,String status,String grantId) {
        String id=Db.id();
        db.jdbc.update("insert into agent_device_authorizations(id,device_hash,user_code_hash,client_name,requested_scopes,status,owner_id,grant_id,created_at,expires_at,token_hours) values (?,?,?,?,?,?,?,?,?,?,?)",
            id,Json.hash("device-"+id),Json.hash("code-"+id),"Synthetic retention fixture","submissions:write",status,user.id,grantId,Timestamp.from(expiry.minusSeconds(600)),Timestamp.from(expiry),1);
        return id;
    }
    private List<String> ids(JsonNode page) {
        var result=new ArrayList<String>();page.path("items").forEach(item->result.add(item.path("id").asText()));return result;
    }

    @Test void methodParameterValidationReturns400InsteadOf500()throws Exception {
        var owner=user();
        var error=call(get("/api/v1/agent/device").param("code","A".repeat(17)),owner.token,null,400);
        assertThat(error.path("code").asText()).isEqualTo("VALIDATION_ERROR");
        assertThat(error.has("requestId")).isTrue();
        call(get("/api/v1/me/agent-grants/page").param("status","UNKNOWN"),owner.token,null,400);
        call(get("/api/v1/me/agent-grants/page").param("page","-1"),owner.token,null,400);
        call(get("/api/v1/me/agent-grants/page").param("size","101"),owner.token,null,400);
    }

    @Test void rateLimitProvidesBrowserReadableRetryDelay()throws Exception {
        String address="rate-fixture-"+UUID.randomUUID(),key=Json.hash("agent-poll-ip:"+address);
        long window=db.jdbc.queryForObject("select floor(unix_timestamp()/900)",Long.class);
        // Cover a possible 15-minute boundary between seeding and the actual HTTP request.
        for(long value:List.of(window,window+1))
            db.jdbc.update("insert into request_limits(key_hash,window_id,hits) values (?,?,900)",key,value);
        var response=mvc.perform(post("/api/v1/agent/device/token").with(r->{r.setRemoteAddr(address);return r;})
            .header("Origin",origins.split(",")[0]).contentType(MediaType.APPLICATION_JSON)
            .content(mapper.writeValueAsBytes(Map.of("deviceCode","synthetic-device")))).andReturn().getResponse();
        assertThat(response.getStatus()).isEqualTo(429);
        assertThat(Long.parseLong(response.getHeader("Retry-After"))).isBetween(1L,900L);
        assertThat(response.getHeader("Access-Control-Expose-Headers")).contains("Retry-After");
        assertThat(mapper.readTree(response.getContentAsString()).path("code").asText()).isEqualTo("RATE_LIMITED");
    }

    @Test void paginatedGrantsExposeOlderActiveEntriesAndKeepAccountsIsolated()throws Exception {
        var owner=user();var other=user();Instant now=Instant.now();
        var active=new ArrayList<String>();
        for(int i=0;i<105;i++)active.add(grant(owner,now.minusSeconds(100),now.plusSeconds(3600),false).id);
        for(int i=0;i<2;i++)grant(owner,now.minusSeconds(7200),now.minusSeconds(60),false);
        grant(owner,now.minusSeconds(7200),now.minusSeconds(60),true);
        var foreign=grant(other,now,now.plusSeconds(3600),false);
        active.sort(Comparator.reverseOrder());
        var first=call(get("/api/v1/me/agent-grants/page").param("status","ACTIVE").param("size","20"),owner.token,null,200);
        var last=call(get("/api/v1/me/agent-grants/page").param("status","ACTIVE").param("size","20").param("page","5"),owner.token,null,200);
        assertThat(first.path("totalElements").asInt()).isEqualTo(105);
        assertThat(first.path("totalPages").asInt()).isEqualTo(6);
        assertThat(ids(first)).containsExactlyElementsOf(active.subList(0,20));
        assertThat(ids(last)).containsExactlyElementsOf(active.subList(100,105));
        assertThat(first.toString()).doesNotContain(foreign.id,"tokenHash","accessToken","revokedAt");
        assertThat(call(get("/api/v1/me/agent-grants/page").param("status","EXPIRED"),owner.token,null,200).path("totalElements").asInt()).isEqualTo(2);
        assertThat(call(get("/api/v1/me/agent-grants/page").param("status","REVOKED"),owner.token,null,200).path("totalElements").asInt()).isEqualTo(1);
        assertThat(call(get("/api/v1/me/agent-grants/page"),owner.token,null,200).path("totalElements").asInt()).isEqualTo(108);
        var legacy=call(get("/api/v1/me/agent-grants"),owner.token,null,200);
        assertThat(legacy.isArray()).isTrue();assertThat(legacy.size()).isEqualTo(100);
        call(get("/api/v1/me/agent-grants/page"),foreign.token,null,403);
    }

    @Test void revokeAllAgentsKeepsBrowserSessionAndOtherAccountsAndStopsApprovedExchange()throws Exception {
        var owner=user();var other=user();Instant now=Instant.now();
        var first=grant(owner,now,now.plusSeconds(3600),false);
        var second=grant(owner,now,now.plusSeconds(3600),false);
        var foreign=grant(other,now,now.plusSeconds(3600),false);
        var pending=call(post("/api/v1/agent/device"),null,Map.of("clientName","Synthetic pending fixture","scopes",Set.of("submissions:write"),"tokenHours",1),201);
        call(post("/api/v1/agent/device/decision"),owner.token,Map.of("userCode",pending.path("userCode").asText(),"approve",true,"scopes",Set.of("submissions:write")),200);
        call(delete("/api/v1/me/agent-grants"),first.token,null,403);
        call(delete("/api/v1/me/agent-grants"),owner.token,null,204);
        call(get("/api/v1/auth/me"),first.token,null,401);
        call(get("/api/v1/auth/me"),second.token,null,401);
        call(get("/api/v1/auth/me"),owner.token,null,200);
        call(get("/api/v1/auth/me"),foreign.token,null,200);
        assertThat(call(post("/api/v1/agent/device/token"),null,Map.of("deviceCode",pending.path("deviceCode").asText()),200).path("status").asText()).isEqualTo("DENIED");
        call(delete("/api/v1/me/agent-grants"),owner.token,null,204);
        assertThat(call(get("/api/v1/me/agent-grants/page").param("status","REVOKED"),owner.token,null,200).path("totalElements").asInt()).isEqualTo(2);
    }

    @Test void retentionIsBoundedAndKeepsRecentRequestsGrantsAuditAndReceipts()throws Exception {
        var owner=user();Instant now=Instant.now();var active=grant(owner,now,now.plusSeconds(3600),false);
        for(String status:List.of("PENDING","APPROVED","CONSUMED"))
            device(owner,now.minusSeconds(8*86400L),status,status.equals("CONSUMED")?active.id:null);
        String recent=device(owner,now.minusSeconds(86400),"CONSUMED",active.id);
        String pending=device(owner,now.plusSeconds(600),"PENDING",null);
        db.jdbc.update("insert into api_write_receipts(owner_id,key_hash,request_hash,target_id,created_at) values (?,?,?,?,?)",
            owner.id,Json.hash("receipt"),Json.hash("request"),Db.id(),Timestamp.from(now.minusSeconds(10*86400L)));
        long auditBefore=db.jdbc.queryForObject("select count(*) from audit_events where actor_id=?",Long.class,owner.id);
        var maintenance=new AgentAuthorizationMaintenance(db,7,2);
        assertThat(maintenance.cleanup()).isEqualTo(2);
        assertThat(db.jdbc.queryForObject("select count(*) from agent_device_authorizations where owner_id=?",Integer.class,owner.id)).isEqualTo(3);
        assertThat(maintenance.cleanup()).isEqualTo(1);
        assertThat(db.jdbc.queryForObject("select count(*) from agent_device_authorizations where id in (?,?)",Integer.class,recent,pending)).isEqualTo(2);
        call(get("/api/v1/auth/me"),active.token,null,200);
        assertThat(db.jdbc.queryForObject("select count(*) from agent_grants where id=?",Integer.class,active.id)).isEqualTo(1);
        assertThat(db.jdbc.queryForObject("select count(*) from audit_events where actor_id=?",Long.class,owner.id)).isEqualTo(auditBefore);
        assertThat(db.jdbc.queryForObject("select count(*) from api_write_receipts where owner_id=?",Integer.class,owner.id)).isEqualTo(1);
    }
}
