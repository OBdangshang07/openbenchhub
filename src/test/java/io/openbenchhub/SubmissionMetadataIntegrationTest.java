package io.openbenchhub;

import com.fasterxml.jackson.databind.*;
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
import org.springframework.transaction.annotation.Transactional;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

@SpringBootTest(properties="app.security.quotas.enabled=true") @AutoConfigureMockMvc @ActiveProfiles("test") @Transactional
class SubmissionMetadataIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired Db db;
    @Autowired jakarta.persistence.EntityManager em;
    private record User(String token,String id) {}

    private JsonNode call(MockHttpServletRequestBuilder request,String token,Object body,int status)throws Exception {
        em.flush();em.clear();
        request.with(r->{r.setRemoteAddr("metadata-fixture-"+UUID.randomUUID());return r;});
        if(token!=null)request.header("Authorization","Bearer "+token);
        if(body!=null)request.contentType("application/json").content(mapper.writeValueAsBytes(body));
        var response=mvc.perform(request).andReturn().getResponse();
        assertThat(response.getStatus()).as(response.getContentAsString(StandardCharsets.UTF_8)).isEqualTo(status);
        em.flush();em.clear();
        return response.getContentAsByteArray().length==0?mapper.createObjectNode():mapper.readTree(response.getContentAsByteArray());
    }
    private User user(boolean admin)throws Exception {
        var response=call(post("/api/v1/auth/register"),null,Map.of("login","mm_"+UUID.randomUUID().toString().replace("-",""),"password","abcdef","displayName","Synthetic metadata author"),201);
        var user=new User(response.path("accessToken").asText(),response.at("/user/id").asText());
        if(admin)db.jdbc.update("update user_accounts set role='ADMIN' where id=?",user.id());
        return user;
    }
    private JsonNode version(User admin)throws Exception {
        var version=call(post("/api/v1/benchmarks"),admin.token(),Map.of("spec",Map.of("title","Synthetic metadata fixture "+UUID.randomUUID(),"category","WRITING","prompt","Isolated metadata test.")),201);
        String id=version.path("id").asText();
        call(post("/api/v1/versions/"+id+"/request-review"),admin.token(),null,200);
        return call(post("/api/v1/admin/versions/"+id+"/review"),admin.token(),Map.of("approve",true),200);
    }
    private String grant(User owner)throws Exception {
        var device=call(post("/api/v1/agent/device"),null,Map.of("clientName","Synthetic metadata CLI","scopes",List.of("submissions:write","submissions:publish"),"tokenHours",1),201);
        call(post("/api/v1/agent/device/decision"),owner.token(),Map.of("userCode",device.path("userCode").asText(),"approve",true,"scopes",List.of("submissions:write","submissions:publish")),200);
        return call(post("/api/v1/agent/device/token"),null,Map.of("deviceCode",device.path("deviceCode").asText()),200).path("accessToken").asText();
    }
    private Map<String,Object> payload(JsonNode version,Map<String,Object> run) {
        return Map.of("manifestHash",version.path("manifestHash").asText(),"run",run,"textContent","Synthetic isolated answer "+UUID.randomUUID());
    }
    private JsonNode upload(String token,JsonNode version,Map<String,Object> run)throws Exception {
        return call(post("/api/v1/versions/"+version.path("id").asText()+"/submissions").header("Idempotency-Key","meta-"+UUID.randomUUID()),token,payload(version,run),201);
    }
    private JsonNode edit(User owner,JsonNode submission,Map<String,Object> change,int status)throws Exception {
        return call(put("/api/v1/submissions/"+submission.path("id").asText()+"/model-metadata"),owner.token(),Map.of("revision",submission.at("/modelMetadata/revision").asLong(),"change",change),status);
    }
    private JsonNode detail(String token,String id)throws Exception {return call(get("/api/v1/submissions/"+id),token,null,200);}

    @Test void agentCanUploadUnknownAndUserCorrectsPublishedDeclarationWithoutChangingSealedEvidence()throws Exception {
        var admin=user(true);var owner=user(false);var version=version(admin);String agent=grant(owner);
        String key="metadata-retry-"+UUID.randomUUID();var body=payload(version,Map.of());
        var draft=call(post("/api/v1/versions/"+version.path("id").asText()+"/submissions").header("Idempotency-Key",key),agent,body,201);
        String id=draft.path("id").asText();
        assertThat(draft.path("benchmarkTitle").asText()).isEqualTo(version.at("/spec/title").asText());
        assertThat(draft.path("benchmarkVersion").asText()).isEqualTo(version.path("number").asText());
        assertThat(draft.at("/modelMetadata/modelStatus").asText()).isEqualTo("PENDING");
        assertThat(draft.path("modelIdentity").isNull()).isTrue();
        var sealed=call(post("/api/v1/submissions/"+id+"/seal"),agent,null,200);
        String hash=sealed.path("contentHash").asText();
        String original=Db.str(db.one("select run_config_json from submissions where id=?",id),"run_config_json");
        var correction=Map.<String,Object>of("model","Synthetic confirmed model "+UUID.randomUUID(),"modelStatus","CONFIRMED","reasoningEffort","provider-max","reasoningStatus","CONFIRMED");
        call(put("/api/v1/submissions/"+id+"/model-metadata"),agent,Map.of("revision",1,"change",correction),403);
        edit(owner,sealed,correction,200);
        var current=detail(null,id);
        assertThat(current.at("/run/model").asText()).isEqualTo(correction.get("model"));
        assertThat(current.at("/run/reasoningEffort").asText()).isEqualTo("provider-max");
        assertThat(current.at("/modelMetadata/modelSource").asText()).isEqualTo("UPLOADER");
        assertThat(current.at("/modelMetadata/canEdit").asBoolean()).isFalse();
        assertThat(current.path("contentHash").asText()).isEqualTo(hash);
        assertThat(Db.str(db.one("select run_config_json from submissions where id=?",id),"run_config_json")).isEqualTo(original);
        var retry=call(post("/api/v1/versions/"+version.path("id").asText()+"/submissions").header("Idempotency-Key",key),agent,body,201);
        assertThat(retry.at("/run/model")).isEqualTo(current.at("/run/model"));
        assertThat(retry.path("id").asText()).isEqualTo(id);
        assertThat(call(get("/api/v1/submissions/"+id+"/model-metadata/history"),null,null,200).size()).isEqualTo(1);
        var reader=user(false);
        call(get("/api/v1/submissions/"+id+"/model-metadata/history"),reader.token(),null,200);
        assertThat(db.jdbc.queryForObject("select count(*) from comparison_exposures where user_id=?",Long.class,reader.id())).isEqualTo(1);
    }

    @Test void batchIsAtomicRejectsStaleAndForeignTargetsAndUnknownNeverCreatesAnIdentity()throws Exception {
        var admin=user(true);var owner=user(false);var other=user(false);var version=version(admin);String agent=grant(owner);
        var one=upload(agent,version,Map.of());var two=upload(agent,version,Map.of());var foreign=upload(other.token(),version,Map.of("model","Synthetic other"));
        var change=Map.of("modelStatus","UNKNOWN","reasoningStatus","NOT_OFFERED");
        var targets=List.of(Map.of("id",one.path("id").asText(),"revision",1),Map.of("id",foreign.path("id").asText(),"revision",1));
        call(post("/api/v1/me/submissions/model-metadata"),owner.token(),Map.of("targets",targets,"change",change),403);
        assertThat(detail(owner.token(),one.path("id").asText()).at("/modelMetadata/revision").asLong()).isEqualTo(1);
        targets=List.of(Map.of("id",one.path("id").asText(),"revision",1),Map.of("id",two.path("id").asText(),"revision",0));
        call(post("/api/v1/me/submissions/model-metadata"),owner.token(),Map.of("targets",targets,"change",change),409);
        targets=List.of(Map.of("id",one.path("id").asText(),"revision",1),Map.of("id",two.path("id").asText(),"revision",1));
        call(post("/api/v1/me/submissions/model-metadata"),owner.token(),Map.of("targets",targets,"change",change),200);
        var current=detail(owner.token(),one.path("id").asText());
        assertThat(current.at("/modelMetadata/pending").asBoolean()).isFalse();
        assertThat(current.at("/modelMetadata/reasoningStatus").asText()).isEqualTo("NOT_OFFERED");
        assertThat(current.path("modelIdentity").isNull()).isTrue();
        var pending=call(get("/api/v1/me/submissions").param("pendingMetadata","true"),owner.token(),null,200);
        assertThat(pending.path("totalElements").asInt()).isZero();
    }

    @Test void privateHistoryAndOwnershipAreEnforcedAndStaleDraftUpdatesCannotOverwriteConfirmation()throws Exception {
        var admin=user(true);var owner=user(false);var other=user(false);var version=version(admin);String agent=grant(owner);
        var draft=upload(agent,version,Map.of("model","Synthetic agent guess","reasoningEffort","high"));String id=draft.path("id").asText();
        call(get("/api/v1/submissions/"+id+"/model-metadata/history"),other.token(),null,404);
        edit(other,draft,Map.of("modelStatus","UNKNOWN"),403);
        edit(owner,draft,Map.of("model","Synthetic actual model","modelStatus","CONFIRMED","reasoningStatus","UNKNOWN"),200);
        call(put("/api/v1/submissions/"+id),agent,Map.of("revision",draft.path("revision").asLong(),"run",Map.of("model","Synthetic agent guess"),"textContent","Synthetic revised text"),409);
        var current=detail(owner.token(),id);
        call(put("/api/v1/submissions/"+id),agent,Map.of("revision",current.path("revision").asLong(),"run",Map.of("model","Synthetic agent guess"),"textContent","Synthetic revised text"),409);
        edit(owner,draft,Map.of("modelStatus","UNKNOWN"),409);
        assertThat(detail(owner.token(),id).at("/run/model").asText()).isEqualTo("Synthetic actual model");
    }

    @Test void modelProfileUsesCorrectionsAndPendingAgentMetadataIsExcludedFromModelRankings()throws Exception {
        var admin=user(true);var owner=user(false);var version=version(admin);String agent=grant(owner);
        var draft=upload(agent,version,Map.of("model","Synthetic guessed model"));String id=draft.path("id").asText();
        var sealed=call(post("/api/v1/submissions/"+id+"/seal"),agent,null,200);
        assertThat(db.jdbc.queryForObject("select model_rank_eligible from effective_submissions where id=?",Boolean.class,id)).isFalse();
        edit(owner,sealed,Map.of("model","Synthetic actual model "+UUID.randomUUID(),"modelStatus","CONFIRMED","reasoningEffort","xhigh","reasoningStatus","CONFIRMED"),200);
        var current=detail(owner.token(),id);String model=current.at("/modelIdentity/id").asText();
        var works=call(get("/api/v1/model-identities/"+model+"/artifacts"),null,null,200);
        assertThat(works.path("items").get(0).path("reasoningEffort").asText()).isEqualTo("xhigh");
        edit(owner,current,Map.of("reasoningStatus","UNKNOWN"),200);
        works=call(get("/api/v1/model-identities/"+model+"/artifacts"),null,null,200);
        assertThat(works.path("items").get(0).path("reasoningEffort").isNull()).isTrue();
        assertThat(db.jdbc.queryForObject("select model_rank_eligible from effective_submissions where id=?",Boolean.class,id)).isTrue();
    }

    @Test void legacyDeclarationsRemainReadableAndFirstCorrectionIsAppendOnly()throws Exception {
        var admin=user(true);var owner=user(false);var version=version(admin);
        var draft=upload(owner.token(),version,Map.of("model","Synthetic legacy model"));String id=draft.path("id").asText();
        db.jdbc.update("delete from submission_model_metadata where submission_id=?",id);
        db.jdbc.update("delete from submission_model_assignments where submission_id=?",id);
        db.jdbc.update("update submissions set model_association_enabled=false where id=?",id);
        var legacy=detail(owner.token(),id);
        assertThat(legacy.at("/modelMetadata/modelSource").asText()).isEqualTo("LEGACY");
        var original=Db.str(db.one("select run_config_json from submissions where id=?",id),"run_config_json");
        edit(owner,legacy,Map.of("reasoningEffort","custom-setting","reasoningStatus","CONFIRMED"),200);
        assertThat(Db.str(db.one("select run_config_json from submissions where id=?",id),"run_config_json")).isEqualTo(original);
        assertThat(detail(owner.token(),id).at("/run/reasoningEffort").asText()).isEqualTo("custom-setting");
        assertThat(db.jdbc.queryForObject("select model_rank_eligible from effective_submissions where id=?",Boolean.class,id)).isTrue();
        assertThat(detail(owner.token(),id).path("modelIdentity").isNull()).isTrue();
    }

    @Test void correctingModelReaggregatesSavedVotesAndSameModelComparisonsAreExcluded()throws Exception {
        var admin=user(true);var owner=user(false);var voter=user(false);var version=version(admin);String vid=version.path("id").asText();
        var a=upload(owner.token(),version,Map.of("model","Synthetic preference A "+UUID.randomUUID()));
        var b=upload(owner.token(),version,Map.of("model","Synthetic preference B "+UUID.randomUUID()));
        a=call(post("/api/v1/submissions/"+a.path("id").asText()+"/seal"),owner.token(),null,200);
        b=call(post("/api/v1/submissions/"+b.path("id").asText()+"/seal"),owner.token(),null,200);
        var pair=call(post("/api/v1/versions/"+vid+"/pairs").param("mode","COMMUNITY"),voter.token(),null,200);
        String pairId=pair.path("id").asText();
        call(post("/api/v1/pairs/"+pairId+"/vote"),voter.token(),Map.of("choice","LEFT"),200);
        var board=call(get("/api/v1/rankings/versions/"+vid+"/preferences"),null,null,200);
        assertThat(board.path("comparisons").asInt()).isEqualTo(1);
        var saved=db.one("select choice,voted_at,left_id,right_id from blind_pairs where id=?",pairId);
        edit(owner,a,Map.of("model",b.at("/run/model").asText(),"modelIdentityId",b.at("/modelIdentity/id").asText(),"modelStatus","CONFIRMED"),200);
        board=call(get("/api/v1/rankings/versions/"+vid+"/preferences"),null,null,200);
        assertThat(board.path("comparisons").asInt()).isZero();
        assertThat(db.one("select choice,voted_at,left_id,right_id from blind_pairs where id=?",pairId)).isEqualTo(saved);
    }

    @Test void administratorAttributionIsEffectiveForLegacyWorksAndCannotBeOverwrittenByUploader()throws Exception {
        var admin=user(true);var owner=user(false);var version=version(admin);
        var a=upload(owner.token(),version,Map.of("model","Synthetic old name","reasoningEffort","high"));String id=a.path("id").asText();
        db.jdbc.update("delete from submission_model_metadata where submission_id=?",id);
        var model=call(post("/api/v1/admin/model-identities"),admin.token(),Map.of("displayName","Synthetic corrected identity "+UUID.randomUUID(),"manufacturer","Synthetic","revision","","variant","","description","","note","Isolated fixture"),201);
        call(put("/api/v1/admin/submissions/"+id+"/model-identity"),admin.token(),Map.of("modelIdentityId",model.path("id").asText(),"note","Isolated attribution correction"),200);
        var current=detail(owner.token(),id);
        assertThat(current.at("/run/model").asText()).isEqualTo(model.path("displayName").asText());
        assertThat(current.at("/modelMetadata/canEdit").asBoolean()).isFalse();
        edit(owner,current,Map.of("modelStatus","UNKNOWN"),409);
    }

    @Test void uploaderCorrectionMarksReferencedSnapshotWithoutRewritingItsEvidence()throws Exception {
        var admin=user(true);var owner=user(false);var version=version(admin);
        var draft=upload(owner.token(),version,Map.of("model","Synthetic snapshot model"));String id=draft.path("id").asText();
        var sealed=call(post("/api/v1/submissions/"+id+"/seal"),owner.token(),null,200);
        String snapshot=UUID.randomUUID().toString();
        String evidence=mapper.writeValueAsString(Map.of("submissions",List.of(id)));
        db.jdbc.update("insert into ranking_snapshots values (?,?,?,?,?,'{}','{}','{}',?)",snapshot,"Synthetic isolated metadata snapshot",Db.now(),admin.id(),"0".repeat(64),evidence);
        var before=db.one("select * from ranking_snapshots where id=?",snapshot);
        edit(owner,sealed,Map.of("reasoningStatus","UNKNOWN"),200);
        assertThat(db.jdbc.queryForObject("select count(*) from ranking_identity_corrections where snapshot_id=?",Long.class,snapshot)).isEqualTo(1);
        assertThat(db.one("select * from ranking_snapshots where id=?",snapshot)).isEqualTo(before);
        assertThat(detail(owner.token(),id).path("contentHash")).isEqualTo(sealed.path("contentHash"));
    }

    @Test void successfulCorrectionsConsumeAccountBudgetAndBudgetRejectionLeavesMetadataUnchanged()throws Exception {
        var admin=user(true);var owner=user(false);var version=version(admin);
        var draft=upload(owner.token(),version,Map.of("model","Synthetic quota fixture"));String id=draft.path("id").asText();
        db.jdbc.update("insert into security_operation_usage values (?,?,'MODEL_METADATA_UPDATE',199,utc_timestamp(6))",UUID.randomUUID().toString(),owner.id());
        edit(owner,draft,Map.of("modelStatus","UNKNOWN"),200);
        var current=detail(owner.token(),id);
        edit(owner,current,Map.of("modelStatus","UNKNOWN"),429);
        assertThat(detail(owner.token(),id).at("/modelMetadata/revision")).isEqualTo(current.at("/modelMetadata/revision"));
        assertThat(db.jdbc.queryForObject("select count(*) from submission_metadata_events where submission_id=?",Long.class,id)).isEqualTo(1);
    }
}
