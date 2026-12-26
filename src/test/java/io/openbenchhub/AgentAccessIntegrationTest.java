package io.openbenchhub;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.openbenchhub.auth.*;
import io.openbenchhub.common.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

@SpringBootTest @AutoConfigureMockMvc @ActiveProfiles("test")
class AgentAccessIntegrationTest {
    @Autowired MockMvc mvc; @Autowired ObjectMapper mapper; @Autowired Db db; @Autowired Users users;
    private static final AtomicInteger ip=new AtomicInteger();
    private record User(String token,String id) {}
    private String unique(){return UUID.randomUUID().toString().replace("-","");}
    private JsonNode call(MockHttpServletRequestBuilder req,String token,Object body,int status) throws Exception {
        if(token!=null)req.header("Authorization","Bearer "+token);
        req.with(r->{r.setRemoteAddr("agent-test-"+ip.incrementAndGet());return r;});
        if(body!=null)req.contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsBytes(body));
        var response=mvc.perform(req).andReturn().getResponse();
        assertThat(response.getStatus()).as("HTTP response status").isEqualTo(status);
        String text=response.getContentAsString(StandardCharsets.UTF_8);
        return text.isBlank()?mapper.createObjectNode():mapper.readTree(text);
    }
    private User user(boolean admin)throws Exception {
        var s=call(post("/api/v1/auth/register"),null,Map.of("login","agent_"+unique(),"password","fixture-password-12345"),201);
        var u=new User(s.path("accessToken").asText(),s.at("/user/id").asText());
        if(admin){var account=users.findById(u.id()).orElseThrow();account.role="ADMIN";users.saveAndFlush(account);}
        return u;
    }
    private JsonNode start(Set<String> scopes)throws Exception {return call(post("/api/v1/agent/device"),null,Map.of("clientName","CLI test fixture","scopes",scopes,"tokenHours",1),201);}
    private JsonNode poll(JsonNode device)throws Exception {return call(post("/api/v1/agent/device/token"),null,Map.of("deviceCode",device.path("deviceCode").asText()),200);}
    private JsonNode approve(User user,JsonNode device,Set<String> scopes)throws Exception {return call(post("/api/v1/agent/device/decision"),user.token(),Map.of("userCode",device.path("userCode").asText(),"approve",true,"scopes",scopes),200);}
    private String grant(User user,Set<String> scopes)throws Exception {var d=start(scopes);approve(user,d,scopes);return poll(d).path("accessToken").asText();}
    private void resetPoll(JsonNode d){db.jdbc.update("update agent_device_authorizations set last_polled_at=null where device_hash=?",Json.hash(d.path("deviceCode").asText()));}

    @Test void approvalIsExplicitOneTimeAndCannotExpandScopes()throws Exception {
        var u=user(false);var scopes=Set.of("submissions:write");var d=start(scopes);
        assertThat(d.path("verificationUriComplete").asText()).contains("/agent/authorize?code=");
        assertThat(poll(d).path("status").asText()).isEqualTo("PENDING");
        assertThat(poll(d).path("status").asText()).isEqualTo("SLOW_DOWN");
        call(get("/api/v1/agent/device").param("code",d.path("userCode").asText()),null,null,401);
        var visible=call(get("/api/v1/agent/device").param("code",d.path("userCode").asText()),u.token(),null,200);
        assertThat(visible.has("deviceCode")).isFalse();
        call(post("/api/v1/agent/device/decision"),u.token(),Map.of("userCode",d.path("userCode").asText(),"approve",true,"scopes",Set.of("benchmarks:write")),400);
        approve(u,d,scopes);resetPoll(d);
        var session=poll(d);assertThat(session.path("status").asText()).isEqualTo("AUTHORIZED");
        assertThat(poll(d).path("status").asText()).isEqualTo("CONSUMED");
        var mine=call(get("/api/v1/me/agent-grants"),u.token(),null,200);
        assertThat(mine.get(0).has("accessToken")).isFalse();assertThat(mine.get(0).has("tokenHash")).isFalse();
        var other=user(false);
        call(delete("/api/v1/me/agent-grants/"+mine.get(0).path("id").asText()),other.token(),null,404);
        call(delete("/api/v1/me/agent-grants/"+mine.get(0).path("id").asText()),u.token(),null,204);
        call(get("/api/v1/auth/me"),session.path("accessToken").asText(),null,401);
    }
    @Test void deniedExpiredAndConcurrentExchangeNeverProduceMultipleTokens()throws Exception {
        var u=user(false);var d=start(Set.of("submissions:write"));
        call(post("/api/v1/agent/device/decision"),u.token(),Map.of("userCode",d.path("userCode").asText(),"approve",false,"scopes",Set.of()),200);
        assertThat(poll(d).path("status").asText()).isEqualTo("DENIED");
        var expired=start(Set.of("submissions:write"));
        db.jdbc.update("update agent_device_authorizations set expires_at=UTC_TIMESTAMP()-INTERVAL 1 SECOND where device_hash=?",Json.hash(expired.path("deviceCode").asText()));
        assertThat(poll(expired).path("status").asText()).isEqualTo("EXPIRED");
        call(post("/api/v1/agent/device/decision"),u.token(),Map.of("userCode",expired.path("userCode").asText(),"approve",true,"scopes",Set.of("submissions:write")),409);
        var concurrent=start(Set.of("submissions:write"));approve(u,concurrent,Set.of("submissions:write"));
        try(var executor=Executors.newVirtualThreadPerTaskExecutor()) {
            var results=executor.invokeAll(List.<Callable<String>>of(()->poll(concurrent).path("status").asText(),()->poll(concurrent).path("status").asText()));
            assertThat(List.of(results.get(0).get(),results.get(1).get())).containsExactlyInAnyOrder("AUTHORIZED","CONSUMED");
        }
    }
    @Test void adminAuthorizationCannotGiveAdminRightsOrCrossScopes()throws Exception {
        var admin=user(true);String token=grant(admin,Set.of("submissions:write"));
        var me=call(get("/api/v1/auth/me"),token,null,200);assertThat(me.path("role").asText()).isEqualTo("USER");assertThat(me.has("agentScopes")).isFalse();
        call(get("/api/v1/admin/users"),token,null,403);
        call(post("/api/v1/benchmarks"),token,Map.of(),403);
        call(post("/api/v1/auth/logout-all"),token,null,403);
        call(post("/api/v1/agent/device"),token,Map.of(),403);
        call(post("/api/v1/agent/device/decision"),token,Map.of(),403);
        call(get("/api/v1/versions/"+Db.id()+"/numeric-key"),token,null,403);
        call(post("/api/v1/submissions/"+Db.id()+"/seal"),token,null,403);
        var file=new MockMultipartFile("file","fixture.txt","text/plain","fixture".getBytes(StandardCharsets.UTF_8));
        call(multipart("/api/v1/assets").file(file).param("purpose","RESOURCE"),token,null,403);
        call(multipart("/api/v1/assets").file(file).param("purpose","SUBMISSION"),token,null,201);
        call(post("/api/v1/auth/logout"),token,null,204);call(get("/api/v1/auth/me"),token,null,401);
    }
    @Test void passwordLogoutAllAndDisableAlsoRevokeApprovedDevices()throws Exception {
        var u=user(false);String token=grant(u,Set.of("submissions:write"));var pending=start(Set.of("benchmarks:write"));approve(u,pending,Set.of("benchmarks:write"));
        call(post("/api/v1/auth/change-password"),u.token(),Map.of("currentPassword","fixture-password-12345","newPassword","changed-fixture-12345"),200);
        call(get("/api/v1/auth/me"),token,null,401);assertThat(poll(pending).path("status").asText()).isEqualTo("DENIED");
        var second=user(false);String secondToken=grant(second,Set.of("submissions:write"));
        call(post("/api/v1/auth/logout-all"),second.token(),null,200);call(get("/api/v1/auth/me"),secondToken,null,401);
        var third=user(false);String thirdToken=grant(third,Set.of("submissions:write"));var admin=user(true);
        call(post("/api/v1/admin/users/"+third.id()+"/disable"),admin.token(),Map.of("disabled",true,"note","Test fixture"),200);
        call(get("/api/v1/auth/me"),thirdToken,null,401);
        var last=user(false);String lastToken=grant(last,Set.of("submissions:write"));
        db.jdbc.update("update agent_grants set expires_at=UTC_TIMESTAMP()-INTERVAL 1 SECOND where token_hash=?",Json.hash(lastToken));
        call(get("/api/v1/auth/me"),lastToken,null,401);
    }
    @Test void benchmarkAndAssetWritesAreResumableAndPrivateKeysStayPrivate()throws Exception {
        var u=user(false);var admin=user(true);String token=grant(u,Set.of("benchmarks:write","submissions:write","submissions:publish"));
        var file=new MockMultipartFile("file","fixture-resource.txt","text/plain","Public task fixture".getBytes(StandardCharsets.UTF_8));
        String assetKey="asset-"+unique();
        var asset=call(multipart("/api/v1/assets").file(file).param("purpose","RESOURCE").header("Idempotency-Key",assetKey),token,null,201);
        var assetReplay=call(multipart("/api/v1/assets").file(file).param("purpose","RESOURCE").header("Idempotency-Key",assetKey),token,null,201);
        assertThat(assetReplay.path("id")).isEqualTo(asset.path("id"));
        var changed=new MockMultipartFile("file","fixture-resource.txt","text/plain","Changed fixture".getBytes(StandardCharsets.UTF_8));
        call(multipart("/api/v1/assets").file(changed).param("purpose","RESOURCE").header("Idempotency-Key",assetKey),token,null,409);
        var spec=mapper.createObjectNode();spec.put("title","Agent numeric fixture").put("summary","Isolated fixture").put("category","MATH").put("kind","HOSTED").put("prompt","Return the fixture number").put("license","CC0-1.0").put("attribution","Integration tests");
        spec.putArray("tags").add("fixture");spec.putArray("resourceIds").add(asset.path("id").asText());
        spec.putObject("output").put("kind","TEXT").putArray("requiredFiles");
        spec.putObject("permissions").put("network",false).put("browser",false).put("shell",false).putArray("networkAllowList");
        spec.putObject("limits").put("maxSeconds",60).put("maxAttempts",1).put("maxTokens",1000);
        spec.putObject("evaluation").put("mode","NUMERIC_EXACT").put("instructions","Compare numeric fixture").putArray("criteria");
        var input=Map.of("slug","agent-fixture-"+unique(),"number","1.0.0","spec",spec);String key="benchmark-"+unique();
        var v=call(post("/api/v1/benchmarks").header("Idempotency-Key",key),token,input,201);
        assertThat(call(post("/api/v1/benchmarks").header("Idempotency-Key",key),token,input,201).path("id")).isEqualTo(v.path("id"));
        String id=v.path("id").asText();spec.put("title","Changed title");call(post("/api/v1/benchmarks").header("Idempotency-Key",key),token,input,409);
        call(put("/api/v1/versions/"+id+"/numeric-key"),token,Map.of("expected","42","absoluteTolerance","0","relativeTolerance","0"),200);
        call(post("/api/v1/versions/"+id+"/request-review"),token,null,200);
        call(post("/api/v1/admin/versions/"+id+"/review"),token,Map.of("approve",true,"note","Forbidden self-publish"),403);
        var published=call(post("/api/v1/admin/versions/"+id+"/review"),admin.token(),Map.of("approve",true,"note","Reviewed fixture"),200);
        String fixedPath=java.net.URI.create(published.path("fixedUrl").asText()).getPath();
        var instructions=mvc.perform(get(fixedPath+"/agent.md")).andReturn().getResponse();
        assertThat(instructions.getStatus()).isEqualTo(200);
        assertThat(instructions.getContentAsString()).contains("/agent/client.zip", "obh login --api", "private draft", "Only publish when the user requests it");
        call(get("/api/v1/versions/"+id+"/numeric-key"),null,null,401);
        var run=Map.of("model","fixture-model","provider","fixture","harness","fixture","harnessVersion","1","attempts",1,"humanEdited",false,"networkUsed",false,"durationSeconds",1,"totalTokens",1,"notes","Not an actual model call");
        var submission=call(post("/api/v1/versions/"+id+"/submissions").header("Idempotency-Key","submission-"+unique()),token,Map.of("manifestHash",published.path("manifestHash").asText(),"textContent","42","run",run),201);
        var sealed=call(post("/api/v1/submissions/"+submission.path("id").asText()+"/seal"),token,null,200);
        assertThat(sealed.path("provenance").asText()).isEqualTo("SELF_REPORTED");
        assertThat(sealed.path("status").asText()).isEqualTo("SEALED");
    }
    private JsonNode suiteFixture(User author,User admin,boolean publish)throws Exception {
        var spec=mapper.createObjectNode();
        spec.put("title","Suite Agent fixture").put("summary","Synthetic isolated fixture").put("category","WRITING")
            .put("kind","HOSTED").put("prompt","Write a fixture answer").put("license","CC0-1.0").put("attribution","Integration tests");
        spec.putArray("tags").add("fixture");spec.putArray("resourceIds");
        spec.putObject("output").put("kind","TEXT").putArray("requiredFiles");
        spec.putObject("permissions").put("network",false).put("browser",false).put("shell",false).putArray("networkAllowList");
        spec.putObject("limits").put("maxSeconds",60).put("maxAttempts",1).put("maxTokens",1000);
        var evaluation=spec.putObject("evaluation");evaluation.put("mode","HUMAN_PAIRWISE").put("instructions","Compare synthetic answers");evaluation.putArray("criteria");
        var v=call(post("/api/v1/benchmarks"),author.token(),Map.of("slug","suite-agent-"+unique(),"number","1.0.0","spec",spec),201);
        if(publish){
            call(post("/api/v1/versions/"+v.path("id").asText()+"/request-review"),author.token(),null,200);
            return call(post("/api/v1/admin/versions/"+v.path("id").asText()+"/review"),admin.token(),Map.of("approve",true,"note","Synthetic fixture"),200);
        }
        return v;
    }
    @Test void suiteScopeIsSeparateOwnerBoundResumableAndNeverSelfApproves()throws Exception {
        var author=user(false);var admin=user(true);var other=user(false);
        String oldToken=grant(author,Set.of("benchmarks:write")),token=grant(author,Set.of("suites:write")),otherToken=grant(other,Set.of("suites:write"));
        var v=suiteFixture(author,admin,true);
        var definition=new LinkedHashMap<String,Object>();definition.put("slug","agent-suite-"+unique());definition.put("number","1.0.0");definition.put("title","Synthetic Agent collection");definition.put("minimumRuns",3);definition.put("members",List.of(Map.of("versionId",v.path("id").asText(),"weight",1)));
        call(post("/api/v1/suites"),oldToken,definition,403);
        call(post("/api/v1/benchmarks"),token,Map.of(),403);
        call(get("/api/v1/me/suites"),oldToken,null,403);
        String key="suite-"+unique();
        var s=call(post("/api/v1/suites").header("Idempotency-Key",key),token,definition,200);String id=s.path("id").asText();
        assertThat(call(post("/api/v1/suites").header("Idempotency-Key",key),token,definition,200).path("id")).isEqualTo(s.path("id"));
        definition.put("title","Changed payload");call(post("/api/v1/suites").header("Idempotency-Key",key),token,definition,409);definition.put("title","Synthetic Agent collection");
        call(get("/api/v1/suites/"+id),otherToken,null,404);
        call(put("/api/v1/suites/"+id),otherToken,Map.of("revision",0,"definition",definition),403);
        call(put("/api/v1/suites/"+id),token,Map.of("revision",999,"definition",definition),409);
        call(get("/api/v1/me/suites"),token,null,200);
        var queued=call(post("/api/v1/suites/"+id+"/request-review"),token,null,200);assertThat(queued.path("status").asText()).isEqualTo("IN_REVIEW");
        call(post("/api/v1/admin/suites/"+id+"/review"),token,Map.of("approve",true,"note","Forbidden"),403);
        call(post("/api/v1/admin/suites/"+id+"/publish"),token,null,403);
        call(post("/api/v1/admin/suites/"+id+"/review"),admin.token(),Map.of("approve",true,"note","Private fixture review note"),200);
        var replay=call(post("/api/v1/suites").header("Idempotency-Key",key),token,definition,200);assertThat(replay.path("id")).isEqualTo(s.path("id"));assertThat(replay.path("status").asText()).isEqualTo("PUBLISHED");
        assertThat(call(get("/api/v1/suites/"+id),null,null,200).path("reviewNote").isNull()).isTrue();
        call(put("/api/v1/suites/"+id),token,Map.of("revision",replay.path("revision").asLong(),"definition",definition),409);
    }
    @Test void pendingMemberCannotBePublishedThroughAgentAndFailedCreationCanRetrySameKey()throws Exception {
        var author=user(false);var admin=user(true);var v=suiteFixture(author,admin,false);String versionId=v.path("id").asText();
        String token=grant(author,Set.of("benchmarks:write","suites:write"));
        var input=Map.of("slug","pending-suite-"+unique(),"number","1.0.0","title","Pending synthetic collection","minimumRuns",3,"members",List.of(Map.of("versionId",versionId,"weight",1)));
        String key="pending-suite-"+unique();
        call(post("/api/v1/suites").header("Idempotency-Key",key),token,input,404);
        call(post("/api/v1/versions/"+versionId+"/request-review"),token,null,200);
        call(post("/api/v1/admin/versions/"+versionId+"/review"),token,Map.of("approve",true,"note","Forbidden"),403);
        call(post("/api/v1/admin/versions/"+versionId+"/review"),admin.token(),Map.of("approve",true,"note","Synthetic fixture"),200);
        assertThat(call(post("/api/v1/suites").header("Idempotency-Key",key),token,input,200).path("status").asText()).isEqualTo("DRAFT");
    }
    @Test void allFourScopesRequireExplicitNewAuthorization()throws Exception {
        var author=user(false);var all=Set.of("submissions:write","submissions:publish","benchmarks:write","suites:write");
        var device=start(all);approve(author,device,all);
        var issued=poll(device);assertThat(issued.path("scopes").size()).isEqualTo(4);
        var old=start(Set.of("benchmarks:write"));
        call(post("/api/v1/agent/device/decision"),author.token(),Map.of("userCode",old.path("userCode").asText(),"approve",true,"scopes",Set.of("benchmarks:write","suites:write")),400);
    }
    @Test void agentDiscoveryIsPublicAndDistributionContainsInstallableClient()throws Exception {
        var info=call(get("/api/v1/agent/client"),null,null,200);assertThat(info.path("cliVersion").asText()).isEqualTo("0.7.0");
        var response=mvc.perform(get("/agent/client.zip")).andReturn().getResponse();assertThat(response.getStatus()).isEqualTo(200);
        var names=new ArrayList<String>();
        try(var zip=new java.util.zip.ZipInputStream(new java.io.ByteArrayInputStream(response.getContentAsByteArray()))) {for(var entry=zip.getNextEntry();entry!=null;entry=zip.getNextEntry())names.add(entry.getName());}
        assertThat(names).containsExactlyInAnyOrder("pyproject.toml","obh_cli.py","obh_agent.py","obh_suite.py","obh_images.py","README.md");
    }
}
