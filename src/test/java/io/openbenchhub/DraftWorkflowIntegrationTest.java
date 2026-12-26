package io.openbenchhub;

import com.fasterxml.jackson.databind.*;
import io.openbenchhub.common.Db;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.*;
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
class DraftWorkflowIntegrationTest {
    @Autowired MockMvc mvc; @Autowired ObjectMapper mapper; @Autowired Db db;
    @Autowired jakarta.persistence.EntityManager entityManager;
    private org.springframework.mock.web.MockHttpServletResponse call(MockHttpServletRequestBuilder r,String token,Object body,int status)throws Exception {
        if(token!=null)r.header("Authorization","Bearer "+token);
        r.with(q->{q.setRemoteAddr("draft-test-"+UUID.randomUUID());return q;});
        if(body!=null)r.contentType("application/json").content(mapper.writeValueAsBytes(body));
        var response=mvc.perform(r).andReturn().getResponse();
        assertThat(response.getStatus()).as(response.getContentAsString(StandardCharsets.UTF_8)).isEqualTo(status);return response;
    }
    private JsonNode json(MockHttpServletRequestBuilder r,String token,Object body,int status)throws Exception {return mapper.readTree(call(r,token,body,status).getContentAsByteArray());}
    private String user(boolean admin)throws Exception {
        var s=json(post("/api/v1/auth/register"),null,Map.of("login","dw_"+UUID.randomUUID().toString().replace("-",""),"displayName","Synthetic Draft Author","password","abcdef"),201);
        if(admin){if(entityManager.isJoinedToTransaction())entityManager.flush();db.jdbc.update("update user_accounts set role='ADMIN' where id=?",s.at("/user/id").asText());entityManager.clear();}return s.path("accessToken").asText();
    }
    private JsonNode version(String admin)throws Exception {
        var v=json(post("/api/v1/benchmarks"),admin,Map.of("spec",Map.of("title","Synthetic draft workflow "+UUID.randomUUID(),"category","FRONTEND","prompt","Synthetic isolated workflow fixture.","output",Map.of("kind","STATIC_SITE"))),201);
        String id=v.path("id").asText();call(post("/api/v1/versions/"+id+"/request-review"),admin,null,200);
        return json(post("/api/v1/admin/versions/"+id+"/review"),admin,Map.of("approve",true),200);
    }
    private JsonNode asset(String owner)throws Exception {
        var bytes=new ByteArrayOutputStream();try(var zip=new ZipOutputStream(bytes)) {
            for(var e:Map.of("index.html","<!doctype html><body>Wrong index</body>","app/show.html","<!doctype html><script src='/assets/main.js'></script><body>Chosen entry</body>","app/assets/main.js","console.log('synthetic')").entrySet()){
                zip.putNextEntry(new ZipEntry(e.getKey()));zip.write(e.getValue().getBytes(StandardCharsets.UTF_8));zip.closeEntry();}
        }
        return json(multipart("/api/v1/assets").file(new MockMultipartFile("file","fixture.zip","application/zip",bytes.toByteArray())).param("purpose","SUBMISSION"),owner,null,201);
    }
    private JsonNode draft(String owner,JsonNode version,JsonNode asset)throws Exception {
        return json(post("/api/v1/versions/"+version.path("id").asText()+"/submissions").header("Idempotency-Key","draft-"+UUID.randomUUID()),owner,
            Map.of("manifestHash",version.path("manifestHash").asText(),"assetId",asset.path("id").asText(),"run",Map.of("model","Synthetic draft model "+UUID.randomUUID())),201);
    }
    private Map<String,Object> update(JsonNode draft,String entry) {
        return Map.of("revision",draft.path("revision").asLong(),"assetId",draft.at("/asset/id").asText(),"previewEntrypoint",entry,"run",Map.of("model",draft.at("/run/model").asText(),"reasoningEffort","xhigh"));
    }
    private String preview(String owner,String id,String entry)throws Exception {
        return java.net.URI.create(json(post("/api/v1/submissions/"+id+"/preview-session"),owner,entry==null?Map.of():Map.of("entrypoint",entry),200).path("previewUrl").asText()).getPath();
    }
    private org.springframework.mock.web.MockHttpServletResponse file(String path,int status)throws Exception {
        return call(get("/internal/preview"+path).header("X-Preview-Key",PreviewCompatibilityIntegrationTest.SECRET),null,null,status);
    }
    private String grant(String user,Set<String> scopes)throws Exception {
        var d=json(post("/api/v1/agent/device"),null,Map.of("clientName","Synthetic draft scope fixture","scopes",scopes,"tokenHours",1),201);
        call(post("/api/v1/agent/device/decision"),user,Map.of("userCode",d.path("userCode").asText(),"approve",true,"scopes",scopes),200);
        return json(post("/api/v1/agent/device/token"),null,Map.of("deviceCode",d.path("deviceCode").asText()),200).path("accessToken").asText();
    }
    @Test void draftCapabilitiesRespectAgentScopesWithoutChangingLegacySealingHashes()throws Exception {
        String admin=user(true),owner=user(false);var v=version(admin);var a=asset(owner);var d=draft(owner,v,a);String id=d.path("id").asText();
        var denied=grant(owner,Set.of("benchmarks:write"));var write=grant(owner,Set.of("submissions:write"));
        call(post("/api/v1/submissions/"+id+"/preview-session"),denied,Map.of(),403);
        call(put("/api/v1/submissions/"+id),denied,update(d,"app/show.html"),403);call(delete("/api/v1/submissions/"+id),denied,null,403);
        file(preview(write,id,null),200);call(post("/api/v1/submissions/"+id+"/seal"),write,null,403);
        var content=new LinkedHashMap<String,Object>();content.put("versionId",v.path("id").asText());content.put("manifestHash",v.path("manifestHash").asText());content.put("textContent",null);content.put("run",d.path("run"));content.put("assetSha256",a.path("sha256").asText());
        var canonical=new io.openbenchhub.common.Json(mapper);String expected=io.openbenchhub.common.Json.hash(canonical.canonical(content));
        var sealed=json(post("/api/v1/submissions/"+id+"/seal"),owner,null,200);assertThat(sealed.path("contentHash").asText()).isEqualTo(expected);
        var disposable=draft(owner,v,asset(owner));call(delete("/api/v1/submissions/"+disposable.path("id").asText()),write,null,204);
    }
    @Test void privateCapabilityRequiresOwnershipAndExpiresWithoutLeakingDrafts()throws Exception {
        String admin=user(true),owner=user(false),stranger=user(false);var v=version(admin);var d=draft(owner,v,asset(owner));String id=d.path("id").asText();
        call(get("/api/v1/submissions/"+id),null,null,404);call(get("/api/v1/submissions/"+id),stranger,null,404);
        call(post("/api/v1/submissions/"+id+"/preview-session"),stranger,Map.of(),403);
        file("/submissions/"+id+"/site/index.html",404);
        String path=preview(owner,id,"app/show.html"),prefix=path.substring(0,path.lastIndexOf('/')+1);
        assertThat(file(path,302).getHeader("Location")).isEqualTo(prefix+"app/show.html");
        var response=file(prefix+"app/show.html",200);
        assertThat(response.getContentAsString(StandardCharsets.UTF_8)).contains(prefix+"app/assets/main.js");
        assertThat(response.getHeader("Content-Security-Policy")).contains("sandbox allow-scripts").doesNotContain("allow-same-origin");
        file(prefix+"app/assets/main.js",200);file(prefix+".env.json",404);
        var list=json(get("/api/v1/versions/"+v.path("id").asText()+"/submissions"),null,null,200);assertThat(list.path("items").size()).isZero();
        var publicDraft=json(get("/api/v1/submissions/"+id),owner,null,200);assertThat(publicDraft.path("previewUrl").isNull()).isTrue();
        db.jdbc.update("update draft_preview_sessions set expires_at=date_sub(utc_timestamp(6),interval 1 second) where submission_id=?",id);file(path,404);
        file(preview(admin,id,null),200);
    }
    @Test void editingInvalidatesSessionsRejectsStaleWritesAndSealingFreezesChosenEntry()throws Exception {
        String admin=user(true),owner=user(false);var v=version(admin);var a=asset(owner);var d=draft(owner,v,a);String id=d.path("id").asText();String old=preview(owner,id,null);
        var input=update(d,"app/show.html");var edited=json(put("/api/v1/submissions/"+id),owner,input,200);file(old,404);
        call(put("/api/v1/submissions/"+id),owner,input,409);
        call(put("/api/v1/submissions/"+id),owner,update(edited,"../index.html"),400);
        call(put("/api/v1/submissions/"+id),owner,update(edited,"missing.html"),400);
        String current=preview(owner,id,null);file(current,302);
        var sealed=json(post("/api/v1/submissions/"+id+"/seal"),owner,null,200);file(current,404);
        assertThat(file("/submissions/"+id+"/site/index.html",302).getHeader("Location")).endsWith("/app/show.html");
        call(put("/api/v1/submissions/"+id),owner,update(sealed,"index.html"),409);
        var again=json(post("/api/v1/submissions/"+id+"/seal"),owner,null,200);assertThat(again.path("contentHash")).isEqualTo(sealed.path("contentHash"));
        assertThat(again.at("/asset/sha256")).isEqualTo(a.path("sha256"));assertThat(again.at("/asset/preview/entrypoint").asText()).isEqualTo("index.html");
        var model=again.at("/modelIdentity/id").asText();
        var works=json(get("/api/v1/model-identities/"+model+"/artifacts").param("category","FRONTEND"),null,null,200);
        assertThat(works.path("items").size()).isEqualTo(1);assertThat(works.at("/items/0/benchmarkTitle").asText()).startsWith("Synthetic draft workflow");
        assertThat(works.at("/items/0/reasoningEffort").asText()).isEqualTo("xhigh");assertThat(works.at("/items/0/uploaderDisplayName").asText()).isEqualTo("Synthetic Draft Author");
        var results=json(get("/api/v1/model-identities/"+model+"/results"),null,null,200);assertThat(results.at("/items/0/firstArtifactId").asText()).isEqualTo(id);
        assertThat(results.at("/items/0/artifactCount").asLong()).isEqualTo(1);
    }
    @Test void deletingOwnDraftPreservesSharedAssetAndPublishedWorkButReclaimsUnreferencedAsset()throws Exception {
        String admin=user(true),owner=user(false),stranger=user(false);var v=version(admin);var a=asset(owner);var first=draft(owner,v,a);var second=draft(owner,v,a);String id=first.path("id").asText();String old=preview(owner,id,null);
        call(delete("/api/v1/submissions/"+id),stranger,null,403);call(delete("/api/v1/submissions/"+id),owner,null,204);file(old,404);call(get("/api/v1/submissions/"+id),owner,null,404);
        assertThat(db.jdbc.queryForObject("select count(*) from assets where id=?",Long.class,a.path("id").asText())).isEqualTo(1);
        var sealed=json(post("/api/v1/submissions/"+second.path("id").asText()+"/seal"),owner,null,200);file("/submissions/"+sealed.path("id").asText()+"/site/index.html",200);
        var disposable=draft(owner,v,asset(owner));String discard=disposable.path("id").asText();call(delete("/api/v1/submissions/"+discard),owner,null,204);
        assertThat(db.jdbc.queryForObject("select count(*) from assets where id=?",Long.class,disposable.at("/asset/id").asText())).isZero();
        var mine=json(get("/api/v1/me/submissions"),owner,null,200);assertThat(mine.path("items").size()).isEqualTo(1);
    }
    @Test void ownerVisibilityControlsClosePublicAccessAndNeverOverrideModerationOrRewriteSealedEvidence()throws Exception {
        String admin=user(true),owner=user(false),stranger=user(false);var v=version(admin);var a=asset(owner);var d=draft(owner,v,a);String id=d.path("id").asText(),vid=v.path("id").asText();
        call(post("/api/v1/submissions/"+id+"/hide"),owner,null,409);
        var sealed=json(post("/api/v1/submissions/"+id+"/seal"),owner,null,200);String hash=sealed.path("contentHash").asText(),model=sealed.at("/modelIdentity/id").asText();
        call(post("/api/v1/submissions/"+id+"/hide"),stranger,null,403);call(delete("/api/v1/submissions/"+id),stranger,null,403);
        String denied=grant(owner,Set.of("benchmarks:write")),write=grant(owner,Set.of("submissions:write"));
        call(post("/api/v1/submissions/"+id+"/hide"),denied,null,403);
        var hidden=json(post("/api/v1/submissions/"+id+"/hide"),write,null,200);assertThat(hidden.path("status").asText()).isEqualTo("OWNER_HIDDEN");assertThat(hidden.path("ownerHidden").asBoolean()).isTrue();
        call(post("/api/v1/submissions/"+id+"/hide"),owner,null,200);
        call(post("/api/v1/submissions/"+id+"/restore"),write,null,403);
        call(get("/api/v1/submissions/"+id),null,null,404);call(get("/api/v1/submissions/"+id),stranger,null,404);
        call(get("/api/v1/assets/"+a.path("id").asText()+"/download"),null,null,404);file("/submissions/"+id+"/site/index.html",404);
        assertThat(json(get("/api/v1/versions/"+vid+"/submissions"),null,null,200).path("items").size()).isZero();
        assertThat(json(get("/api/v1/rankings/versions/"+vid+"/preferences"),null,null,200).path("entries").size()).isZero();
        assertThat(json(get("/api/v1/model-identities/"+model+"/artifacts"),admin,null,200).path("items").size()).isZero();
        call(post("/api/v1/admin/submissions/"+id+"/hide"),admin,Map.of("note","Synthetic moderation"),204);
        var stillHidden=json(post("/api/v1/submissions/"+id+"/restore"),owner,null,200);assertThat(stillHidden.path("status").asText()).isEqualTo("HIDDEN");
        call(post("/api/v1/submissions/"+id+"/hide"),owner,null,200);
        call(post("/api/v1/admin/submissions/"+id+"/restore"),admin,Map.of("note","Synthetic moderator restore"),204);
        assertThat(json(get("/api/v1/submissions/"+id),owner,null,200).path("status").asText()).isEqualTo("OWNER_HIDDEN");
        var restored=json(post("/api/v1/submissions/"+id+"/restore"),owner,null,200);assertThat(restored.path("status").asText()).isEqualTo("SEALED");assertThat(restored.path("contentHash").asText()).isEqualTo(hash);
        file("/submissions/"+id+"/site/index.html",200);
        call(delete("/api/v1/submissions/"+id),owner,null,204);call(delete("/api/v1/submissions/"+id),owner,null,204);
        call(get("/api/v1/submissions/"+id),owner,null,404);call(get("/api/v1/submissions/"+id),null,null,404);file("/submissions/"+id+"/site/index.html",404);
        call(get("/api/v1/assets/"+a.path("id").asText()+"/download"),null,null,404);
        call(post("/api/v1/submissions/"+id+"/restore"),owner,null,404);call(post("/api/v1/submissions/"+id+"/seal"),owner,null,409);
        assertThat(db.jdbc.queryForObject("select content_hash from submissions where id=?",String.class,id)).isEqualTo(hash);
        assertThat(db.jdbc.queryForObject("select sha256 from assets where id=?",String.class,a.path("id").asText())).isEqualTo(a.path("sha256").asText());
        assertThat(json(get("/api/v1/me/submissions"),owner,null,200).path("items").size()).isZero();
    }
    @Test @org.springframework.transaction.annotation.Transactional
    void optingOutOfAssociationPersistsAcrossRetriesEditsAndAutomaticBackfill()throws Exception {
        // The shared test schema also holds projection-only legacy rows with no model declaration.
        // Exclude unrelated rows inside this rolled-back transaction so backfill tests only its fixtures.
        db.jdbc.update("update submissions s left join submission_model_assignments a on a.submission_id=s.id set s.model_association_enabled=false where a.submission_id is null");
        String admin=user(true),owner=user(false);var v=version(admin);var a=asset(owner);String name="Synthetic unlinked "+UUID.randomUUID(),vid=v.path("id").asText(),key="unlinked-"+UUID.randomUUID();
        var input=Map.of("manifestHash",v.path("manifestHash").asText(),"assetId",a.path("id").asText(),"run",Map.of("model",name,"reasoningEffort","xhigh"),"associateModel",false);
        var d=json(post("/api/v1/versions/"+vid+"/submissions").header("Idempotency-Key",key),owner,input,201);String id=d.path("id").asText();
        assertThat(d.path("modelIdentity").isNull()).isTrue();assertThat(d.path("modelAssociationEnabled").asBoolean()).isFalse();
        assertThat(json(post("/api/v1/versions/"+vid+"/submissions").header("Idempotency-Key",key),owner,input,201).path("id").asText()).isEqualTo(id);
        var edited=json(put("/api/v1/submissions/"+id),owner,update(d,"app/show.html"),200);assertThat(edited.path("modelIdentity").isNull()).isTrue();
        var legacy=draft(owner,v,asset(owner));String legacyId=legacy.path("id").asText();
        db.jdbc.update("delete from submission_model_assignments where submission_id=?",legacyId);
        call(post("/api/v1/admin/model-identities/backfill"),admin,Map.of("limit",100,"note","Synthetic opt-out verification"),200);
        assertThat(db.jdbc.queryForObject("select count(*) from submission_model_assignments where submission_id=?",Long.class,id)).isZero();
        assertThat(db.jdbc.queryForObject("select count(*) from submission_model_assignments where submission_id=?",Long.class,legacyId)).isEqualTo(1);
        var enable=new HashMap<String,Object>(update(edited,"app/show.html"));enable.put("associateModel",true);
        var linked=json(put("/api/v1/submissions/"+id),owner,enable,200);assertThat(linked.at("/modelIdentity/id").asText()).isNotBlank();
        var disable=new HashMap<String,Object>(update(linked,"app/show.html"));disable.put("associateModel",false);
        var unlinked=json(put("/api/v1/submissions/"+id),owner,disable,200);assertThat(unlinked.path("modelIdentity").isNull()).isTrue();
        var sealed=json(post("/api/v1/submissions/"+id+"/seal"),owner,null,200);assertThat(sealed.path("modelIdentity").isNull()).isTrue();
        assertThat(sealed.at("/run/reasoningEffort").asText()).isEqualTo("xhigh");
    }
    @Test void hiddenAndDeletedArtifactsInvalidateIssuedPairsWhileKeepingPreviouslySealedVotes()throws Exception {
        String admin=user(true),owner=user(false),voter=user(false);var v=version(admin);String vid=v.path("id").asText();var ids=new ArrayList<String>();
        for(int n=0;n<2;n++) {
            var a=json(multipart("/api/v1/assets").file(new MockMultipartFile("file","synthetic-pair.html","text/html",("<!doctype html><body>Synthetic distinct pair "+UUID.randomUUID()).getBytes(StandardCharsets.UTF_8))).param("purpose","SUBMISSION"),owner,null,201);
            var d=draft(owner,v,a);ids.add(json(post("/api/v1/submissions/"+d.path("id").asText()+"/seal"),owner,null,200).path("id").asText());
        }
        var p=json(post("/api/v1/versions/"+vid+"/pairs").param("mode","COMMUNITY"),voter,null,200);String pair=p.path("id").asText(),id=ids.getFirst();
        call(post("/api/v1/submissions/"+id+"/hide"),owner,null,200);
        call(get("/api/v1/pairs/"+pair),voter,null,404);call(post("/api/v1/pairs/"+pair+"/vote"),voter,Map.of("choice","LEFT"),404);
        call(post("/api/v1/submissions/"+id+"/restore"),owner,null,200);call(post("/api/v1/pairs/"+pair+"/vote"),voter,Map.of("choice","LEFT"),200);
        call(delete("/api/v1/submissions/"+id),owner,null,204);
        assertThat(db.jdbc.queryForObject("select choice from blind_pairs where id=?",String.class,pair)).isEqualTo("LEFT");
        assertThat(json(get("/api/v1/rankings/versions/"+vid+"/preferences"),null,null,200).path("comparisons").asInt()).isZero();
        call(get("/api/v1/pairs/"+pair),voter,null,404);
    }
    @Test void disablingAccountRevokesPrivateDraftPreviewImmediately()throws Exception {
        String admin=user(true),owner=user(false);var v=version(admin);var d=draft(owner,v,asset(owner));String id=d.path("id").asText();
        String path=preview(owner,id,null);file(path,200);
        String ownerId=json(get("/api/v1/auth/me"),owner,null,200).path("id").asText();
        call(post("/api/v1/admin/users/"+ownerId+"/disable"),admin,Map.of("disabled",true,"note","Synthetic containment fixture"),200);
        file(path,404);call(get("/api/v1/auth/me"),owner,null,401);
        assertThat(db.jdbc.queryForObject("select count(*) from draft_preview_sessions where submission_id=?",Long.class,id)).isZero();
        assertThat(db.jdbc.queryForObject("select status from submissions where id=?",String.class,id)).isEqualTo("DRAFT");
    }

    @Test void normalUploadsAcceptExactlyFiftyMiBAndRejectOneByteMoreWithoutSavingAssets()throws Exception {
        String owner=user(false);int limit=50*1024*1024;byte[] bytes=new byte[limit];
        var a=json(multipart("/api/v1/assets").file(new MockMultipartFile("file","synthetic-boundary.txt","text/plain",bytes)).param("purpose","SUBMISSION"),owner,null,201);
        assertThat(a.path("sizeBytes").asLong()).isEqualTo(limit);
        bytes=new byte[limit+1];call(multipart("/api/v1/assets").file(new MockMultipartFile("file","synthetic-over-limit.txt","text/plain",bytes)).param("purpose","SUBMISSION"),owner,null,413);
        assertThat(json(get("/api/v1/assets/mine"),owner,null,200).path("items").size()).isEqualTo(1);
    }
}
