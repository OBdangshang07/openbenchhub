package io.openbenchhub;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.openbenchhub.benchmark.BenchmarkSpec;
import io.openbenchhub.common.Db;
import io.openbenchhub.common.Json;
import io.openbenchhub.submission.RunConfig;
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
class SimplifiedAuthoringIntegrationTest {
    @Autowired MockMvc mvc; @Autowired ObjectMapper mapper; @Autowired Db db; @Autowired Json json;
    private JsonNode call(MockHttpServletRequestBuilder request,String token,Object body,int expected)throws Exception {
        if(token!=null)request.header("Authorization","Bearer "+token);
        request.with(r->{r.setRemoteAddr("simple-fixture-"+UUID.randomUUID());return r;});
        if(body!=null)request.contentType("application/json").content(mapper.writeValueAsBytes(body));
        var response=mvc.perform(request).andReturn().getResponse();
        assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(expected);
        String text=response.getContentAsString(StandardCharsets.UTF_8);
        return text.isBlank()?mapper.createObjectNode():mapper.readTree(text);
    }
    private String user(boolean admin)throws Exception {
        var response=call(post("/api/v1/auth/register"),null,Map.of("login","simple_"+UUID.randomUUID().toString().replace("-",""),"password","abcdef"),201);
        if(admin)db.jdbc.update("update user_accounts set role='ADMIN' where id=?",response.at("/user/id").asText());
        return response.path("accessToken").asText();
    }
    private ObjectNode spec(String category){return mapper.createObjectNode().put("title","精简表单隔离测试").put("category",category).put("prompt","按题意完成任务。");}
    private JsonNode publish(String admin,ObjectNode spec)throws Exception {
        var v=call(post("/api/v1/benchmarks"),admin,Map.of("spec",spec),201);
        call(post("/api/v1/versions/"+v.path("id").asText()+"/request-review"),admin,null,200);
        return call(post("/api/v1/admin/versions/"+v.path("id").asText()+"/review"),admin,Map.of("approve",true,"note","Synthetic acceptance"),200);
    }
    @Test void approvalAcceptsOmittedNullEmptyOrWhitespaceNotes()throws Exception {
        String admin=user(true);
        for(var body:List.of(mapper.createObjectNode().put("approve",true),
                mapper.createObjectNode().put("approve",true).putNull("note"),
                mapper.createObjectNode().put("approve",true).put("note",""),
                mapper.createObjectNode().put("approve",true).put("note"," \n\t"))){
            var draft=call(post("/api/v1/benchmarks"),admin,Map.of("spec",spec("FRONTEND")),201);
            String id=draft.path("id").asText();
            call(post("/api/v1/versions/"+id+"/request-review"),admin,null,200);
            var published=call(post("/api/v1/admin/versions/"+id+"/review"),admin,body,200);
            assertThat(published.path("status").asText()).isEqualTo("PUBLISHED");
            assertThat(published.path("reviewNote").asText()).isEmpty();
            assertThat(published.path("manifestHash").asText()).hasSize(64);
            assertThat(db.jdbc.queryForObject("select note from audit_events where subject_id=? and action='VERSION_PUBLISHED'",String.class,id)).isEmpty();
        }
        var schema=call(get("/v3/api-docs"),null,null,200).at("/components/schemas/io.openbenchhub.benchmark.BenchmarkService.ReviewInput");
        assertThat(schema.path("properties").has("note")).isTrue();
        assertThat(schema.path("required").toString()).doesNotContain("\"note\"");
    }
    @Test void rejectionStillRequiresAReasonAndInvalidReviewsKeepTheVersionPending()throws Exception {
        String admin=user(true),outsider=user(false);
        var draft=call(post("/api/v1/benchmarks"),admin,Map.of("spec",spec("FRONTEND")),201);
        String id=draft.path("id").asText(),url="/api/v1/admin/versions/"+id+"/review";
        call(post("/api/v1/versions/"+id+"/request-review"),admin,null,200);
        call(post(url),outsider,Map.of("approve",true),403);
        for(var body:List.of(mapper.createObjectNode().put("approve",false),
                mapper.createObjectNode().put("approve",false).putNull("note"),
                mapper.createObjectNode().put("approve",false).put("note",""),
                mapper.createObjectNode().put("approve",false).put("note"," \n\t"))){
            var error=call(post(url),admin,body,400);
            assertThat(error.path("code").asText()).isEqualTo("REVIEW_NOTE_REQUIRED");
            assertThat(call(get("/api/v1/versions/"+id),admin,null,200).path("status").asText()).isEqualTo("IN_REVIEW");
        }
        var error=call(post(url),admin,Map.of("approve",true,"note","x".repeat(2001)),400);
        assertThat(error.path("fields").has("note")).isTrue();
        assertThat(db.jdbc.queryForObject("select count(*) from audit_events where subject_id=? and action in ('VERSION_PUBLISHED','VERSION_REJECTED')",Integer.class,id)).isZero();
        var rejected=call(post(url),admin,Map.of("approve",false,"note","  请补充清晰的任务要求。  "),200);
        assertThat(rejected.path("status").asText()).isEqualTo("REJECTED");
        assertThat(rejected.path("reviewNote").asText()).isEqualTo("请补充清晰的任务要求。");
    }
    @Test void minimalBenchmarkHasStableDefaultsAndIdempotentGeneratedLink()throws Exception {
        String token=user(false),key="simple-"+UUID.randomUUID();var body=Map.of("spec",spec("WRITING"));
        var first=call(post("/api/v1/benchmarks").header("Idempotency-Key",key),token,body,201);
        var retry=call(post("/api/v1/benchmarks").header("Idempotency-Key",key),token,body,201);
        assertThat(retry.path("id")).isEqualTo(first.path("id"));
        assertThat(first.path("slug").asText()).matches("bench-[a-f0-9]{32}");
        assertThat(first.path("number").asText()).isEqualTo("1.0.0");
        assertThat(first.at("/spec/license").asText()).isEqualTo("未注明");
        assertThat(first.at("/spec/limits/maxSeconds").asInt()).isEqualTo(3600);
        assertThat(first.at("/spec/evaluation/criteria/0/weight").asInt()).isEqualTo(100);
        call(post("/api/v1/versions/"+first.path("id").asText()+"/request-review"),token,null,200);
        for(String category:List.of("FRONTEND","BACKEND","ALGORITHM","MATH","RESEARCH")){
            var v=call(post("/api/v1/benchmarks"),token,Map.of("spec",spec(category)),201);
            assertThat(v.at("/spec/output/kind").asText()).isEqualTo(category.equals("FRONTEND")?"STATIC_SITE":Set.of("BACKEND","ALGORITHM").contains(category)?"FILES":"TEXT");
        }
    }
    @Test void minimalSubmissionRemainsUnknownAndVisibleButDoesNotEnterComparableRankings()throws Exception {
        String admin=user(true),owner=user(false);var version=publish(admin,spec("WRITING"));String vid=version.path("id").asText();
        var body=Map.of("manifestHash",version.path("manifestHash").asText(),"run",Map.of("model","Minimal synthetic model "+UUID.randomUUID()),"textContent","Synthetic answer");
        var draft=call(post("/api/v1/versions/"+vid+"/submissions").header("Idempotency-Key","simple-"+UUID.randomUUID()),owner,body,201);
        assertThat(draft.path("conditionStatus").asText()).isEqualTo("INCOMPLETE_DECLARATION");
        for(String field:List.of("provider","harness","harnessVersion","attempts","humanEdited","networkUsed","durationSeconds","totalTokens"))assertThat(draft.at("/run/"+field).isNull()).as(field).isTrue();
        String sid=draft.path("id").asText();call(post("/api/v1/submissions/"+sid+"/seal"),owner,null,200);
        call(get("/api/v1/submissions/"+sid),null,null,200);
        var board=call(get("/api/v1/rankings/versions/"+vid),null,null,200);assertThat(board.path("entries").size()).isZero();
        String mid=draft.at("/modelIdentity/id").asText();
        var profile=call(get("/api/v1/model-identities/"+mid+"/profile").param("scope","VERSION").param("contextId",vid),null,null,200);
        String config=profile.path("selectedConfiguration").asText();assertThat(profile.at("/configurations/0/attempts").isNull()).isTrue();
        var artifacts=call(get("/api/v1/model-identities/"+mid+"/artifacts").param("configuration",config),null,null,200);
        assertThat(artifacts.path("totalElements").asInt()).isEqualTo(1);
        call(get("/api/v1/model-identities/"+mid+"/results").param("configuration",config),null,null,200);
        var stored=db.one("select content_hash,run_config_json from submissions where id=?",sid);
        call(get("/api/v1/model-identities/"+mid+"/profile").param("scope","VERSION").param("contextId",vid),null,null,200);
        assertThat(db.one("select content_hash,run_config_json from submissions where id=?",sid)).isEqualTo(stored);
    }
    @Test void OptionalDoesNotAcceptInvalidMeasurementsOrRemoveTaskAndSourceRules()throws Exception {
        String token=user(true);var v=publish(token,spec("WRITING"));
        for(var bad:List.of(Map.of("durationSeconds",-1),Map.of("attempts",0),Map.of("totalTokens",100000001))){
            var run=new HashMap<String,Object>(bad);run.put("model","Synthetic");
            call(post("/api/v1/versions/"+v.path("id").asText()+"/submissions").header("Idempotency-Key","simple-"+UUID.randomUUID()),token,Map.of("manifestHash",v.path("manifestHash").asText(),"run",run,"textContent","answer"),400);
        }
        call(post("/api/v1/benchmarks"),token,Map.of("spec",spec("WRITING").put("prompt"," ")),400);
        call(post("/api/v1/benchmarks"),token,Map.of("spec",spec("WRITING").put("kind","EXTERNAL_INDEX")),400);
        var numeric=spec("MATH");numeric.putObject("evaluation").put("mode","NUMERIC_EXACT");
        var draft=call(post("/api/v1/benchmarks"),token,Map.of("spec",numeric),201);
        call(post("/api/v1/versions/"+draft.path("id").asText()+"/request-review"),token,null,400);
    }
    @Test void completeLegacyDeclarationsAndFrozenDefinitionsRoundTripUnchanged()throws Exception {
        String legacy="{\"model\":\"M\",\"provider\":\"P\",\"harness\":\"H\",\"harnessVersion\":\"1\",\"attempts\":1,\"humanEdited\":false,\"networkUsed\":false,\"durationSeconds\":20,\"totalTokens\":200,\"notes\":\"\"}";
        RunConfig run=mapper.readValue(legacy,RunConfig.class);
        assertThat(json.canonical(run)).isEqualTo(json.canonical(mapper.readTree(legacy)));
        BenchmarkSpec spec=mapper.treeToValue(spec("WRITING"),BenchmarkSpec.class);
        assertThat(run.comparable(spec)).isTrue();String frozen=json.canonical(spec);
        assertThat(json.canonical(mapper.readValue(frozen,BenchmarkSpec.class))).isEqualTo(frozen);
        assertThat(mapper.readValue("{\"model\":\"M\",\"humanEdited\":true}",RunConfig.class).outsideRules(spec)).isTrue();
    }
    @Test void optionalReasoningRoundTripsWithoutChangingLegacyHashesOrModelIdentity()throws Exception {
        String admin=user(true),owner=user(false);var version=publish(admin,spec("WRITING"));String vid=version.path("id").asText();
        String model="Reasoning fixture "+UUID.randomUUID();var identityIds=new HashSet<String>();
        for(String effort:List.of("", "high", "provider-specific-max")) {
            String key="reasoning-"+UUID.randomUUID();var run=mapper.createObjectNode().put("model",model);
            if(!effort.isEmpty())run.put("reasoningEffort"," "+effort+" ");
            var body=Map.of("manifestHash",version.path("manifestHash").asText(),"run",run,"textContent","Synthetic answer");
            var created=call(post("/api/v1/versions/"+vid+"/submissions").header("Idempotency-Key",key),owner,body,201);
            String sid=created.path("id").asText();identityIds.add(created.at("/modelIdentity/id").asText());
            if(effort.isEmpty()) {
                assertThat(created.path("run").has("reasoningEffort")).isFalse();
                // Explicit null/whitespace must replay the same pre-existing omitted-field request hash.
                for(var blank:List.of(mapper.nullNode(),mapper.getNodeFactory().textNode("  "))) {
                    run.set("reasoningEffort",blank);
                    assertThat(call(post("/api/v1/versions/"+vid+"/submissions").header("Idempotency-Key",key),owner,body,201).path("id").asText()).isEqualTo(sid);
                }
            }else {
                assertThat(created.at("/run/reasoningEffort").asText()).isEqualTo(effort);
                run.put("reasoningEffort","different");
                call(post("/api/v1/versions/"+vid+"/submissions").header("Idempotency-Key",key),owner,body,409);
            }
            call(post("/api/v1/submissions/"+sid+"/seal"),owner,null,200);
            var stored=db.one("select content_hash,run_config_json from submissions where id=?",sid);
            var read=call(get("/api/v1/submissions/"+sid),null,null,200);
            assertThat(read.at("/run/reasoningEffort").asText("")).isEqualTo(effort);
            assertThat(db.one("select content_hash,run_config_json from submissions where id=?",sid)).isEqualTo(stored);
        }
        assertThat(identityIds).hasSize(1);
        var profile=call(get("/api/v1/model-identities/"+identityIds.iterator().next()+"/profile").param("scope","VERSION").param("contextId",vid),null,null,200);
        assertThat(profile.path("configurations").size()).isEqualTo(3);
        for(var config:profile.path("configurations")) {
            var artifacts=call(get("/api/v1/model-identities/"+identityIds.iterator().next()+"/artifacts").param("configuration",config.path("key").asText()),null,null,200);
            assertThat(artifacts.path("totalElements").asInt()).isEqualTo(1);
        }
        var tooLong=Map.of("manifestHash",version.path("manifestHash").asText(),"run",Map.of("model",model,"reasoningEffort","x".repeat(81)),"textContent","Synthetic answer");
        var error=call(post("/api/v1/versions/"+vid+"/submissions").header("Idempotency-Key","invalid-"+UUID.randomUUID()),owner,tooLong,400);
        assertThat(error.path("fields").has("run.reasoningEffort")).isTrue();
    }
}
