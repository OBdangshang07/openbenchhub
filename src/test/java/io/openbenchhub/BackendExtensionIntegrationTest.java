package io.openbenchhub;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import io.openbenchhub.auth.*;
import io.openbenchhub.benchmark.Versions;
import io.openbenchhub.common.Json;
import io.openbenchhub.review.BlindPairs;
import io.openbenchhub.storage.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.request.*;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

@SpringBootTest @AutoConfigureMockMvc @ActiveProfiles("test")
class BackendExtensionIntegrationTest {
    @Autowired io.openbenchhub.common.Db db;
    @Autowired io.openbenchhub.execution.ExecutionService execution;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired Users users;
    @Autowired Versions versions;
    @Autowired BlindPairs pairs;
    @Autowired LocalStorage storage;
    private static final AtomicInteger ip = new AtomicInteger();
    private record User(String token, String id, String login) {}
    private record Result(int status, JsonNode json, MockHttpServletResponseView response) {}
    private record MockHttpServletResponseView(String text, Map<String, String> headers) {}
    private String suffix() { return UUID.randomUUID().toString().replace("-", "").substring(0, 12); }
    private User user(boolean admin) throws Exception {
        String login = "u_" + suffix();
        var result = call(post("/api/v1/auth/register"), null, Map.of("login", login, "password", "test-password-12345"));
        assertThat(result.status).as(result.response.text).isEqualTo(201);
        String id = result.json.at("/user/id").asText();
        if (admin) { var account = users.findById(id).orElseThrow(); account.role = "ADMIN"; users.saveAndFlush(account); }
        return new User(result.json.path("accessToken").asText(), id, login);
    }
    private Result call(MockHttpServletRequestBuilder builder, User actor, Object body) throws Exception {
        if (actor != null) builder.header("Authorization", "Bearer " + actor.token);
        builder.with(req -> { req.setRemoteAddr("test-client-" + ip.incrementAndGet()); return req; });
        if (body != null) builder.contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsBytes(body));
        var response = mvc.perform(builder).andReturn().getResponse();
        String text = response.getContentAsString(StandardCharsets.UTF_8);
        JsonNode parsed;
        try { parsed = mapper.readTree(text); } catch (Exception ex) { parsed = mapper.createObjectNode(); }
        var headers = new HashMap<String, String>(); response.getHeaderNames().forEach(h -> headers.put(h.toLowerCase(), response.getHeader(h)));
        return new Result(response.getStatus(), parsed == null ? mapper.createObjectNode() : parsed, new MockHttpServletResponseView(text, headers));
    }
    private ObjectNode spec(String category, String mode, String output) {
        var node = mapper.createObjectNode();
        node.put("title", "Integration fixture — " + suffix()).put("summary", "Explicit test fixture, never a real model result")
            .put("category", category).put("kind", "HOSTED").put("prompt", "Complete the fixture task.")
            .put("license", "CC0-1.0").put("attribution", "OpenBenchHub integration tests");
        node.putArray("tags").add("test-fixture"); node.putArray("resourceIds");
        var out = node.putObject("output"); out.put("kind", output); var required = out.putArray("requiredFiles");
        if (output.equals("STATIC_SITE")) required.add("index.html");
        var permission = node.putObject("permissions"); permission.put("network", false).put("browser", true).put("shell", false).putArray("networkAllowList");
        node.putObject("limits").put("maxSeconds", 3600).put("maxAttempts", 1).put("maxTokens", 100000);
        var evaluation = node.putObject("evaluation"); evaluation.put("mode", mode).put("instructions", "Evaluate the submitted artifact against the stated task.");
        evaluation.putArray("criteria");
        return node;
    }
    private JsonNode createVersion(User author, ObjectNode spec) throws Exception {
        var result = call(post("/api/v1/benchmarks"), author, Map.of("slug", "fixture-" + suffix(), "number", "1.0.0", "spec", spec));
        assertThat(result.status).as(result.response.text).isEqualTo(201); return result.json;
    }
    private JsonNode publish(User author, User admin, JsonNode version) throws Exception {
        String id = version.path("id").asText();
        var requested = call(post("/api/v1/versions/" + id + "/request-review"), author, null);
        assertThat(requested.status).as(requested.response.text).isEqualTo(200);
        var result = call(post("/api/v1/admin/versions/" + id + "/review"), admin, Map.of("approve", true, "note", "Reviewed integration fixture"));
        assertThat(result.status).as(result.response.text).isEqualTo(200); return result.json;
    }
    private Map<String, Object> run() { return Map.of("model", "fixture-model", "provider", "fixture-provider", "harness", "fixture-harness", "harnessVersion", "1.0", "attempts", 1, "humanEdited", false, "networkUsed", false, "durationSeconds", 20, "totalTokens", 100, "notes", "Synthetic integration test metadata"); }
    private JsonNode submit(User owner, JsonNode version, String text, String assetId) throws Exception {
        var body = new LinkedHashMap<String, Object>(); body.put("manifestHash", version.path("manifestHash").asText()); body.put("run", run());
        if (text != null) body.put("textContent", text); if (assetId != null) body.put("assetId", assetId);
        var created = call(post("/api/v1/versions/" + version.path("id").asText() + "/submissions").header("Idempotency-Key", "test-" + suffix()), owner, body);
        assertThat(created.status).as(created.response.text).isEqualTo(201);
        var sealed = call(post("/api/v1/submissions/" + created.json.path("id").asText() + "/seal"), owner, null);
        assertThat(sealed.status).as(sealed.response.text).isEqualTo(200); return sealed.json;
    }
    private Result upload(User owner, String filename, byte[] bytes, String purpose) throws Exception {
        var file = new MockMultipartFile("file", filename, "application/octet-stream", bytes);
        return call(multipart("/api/v1/assets").file(file).param("purpose", purpose), owner, null);
    }
    private byte[] zip(Map<String, byte[]> files) throws Exception {
        var output = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(output)) {
            for (var entry : files.entrySet()) { zip.putNextEntry(new ZipEntry(entry.getKey())); zip.write(entry.getValue()); zip.closeEntry(); }
        }
        return output.toByteArray();
    }


    @BeforeEach @AfterEach void stopFixtureWorkers() { db.jdbc.update("update workers set enabled=false");db.jdbc.update("update execution_jobs set status='CANCELLED' where status in ('QUEUED','RUNNING')"); }
    @Test void collectionsTagsPaginationAndReportsRespectVisibility() throws Exception {
        var owner=user(false);var admin=user(true);var other=user(false);
        var published=publish(owner,admin,createVersion(owner,spec("WRITING","HUMAN_PAIRWISE","TEXT")));
        assertThat(call(get("/api/v1/benchmarks").param("tag","absent-"+suffix()),null,null).json.path("totalElements").asInt()).isZero();
        assertThat(call(get("/api/v1/benchmarks").param("tag","test-fixture"),null,null).json.path("totalElements").asInt()).isPositive();
        assertThat(call(get("/api/v1/me/versions").param("size","1"),owner,null).json.at("/items/0/id")).isEqualTo(published.path("id"));
        var created=call(post("/api/v1/collections"),owner,Map.of("slug","collection-"+suffix(),"title","Test collection","description","Fixture only","versionIds",List.of(published.path("id").asText())));
        assertThat(created.status).as(created.response.text).isEqualTo(200);String id=created.json.path("id").asText();
        assertThat(call(get("/api/v1/collections/"+id),other,null).status).isEqualTo(404);
        assertThat(call(post("/api/v1/admin/collections/"+id+"/publish"),owner,null).status).isEqualTo(403);
        assertThat(call(post("/api/v1/admin/collections/"+id+"/publish"),admin,null).status).isEqualTo(200);
        assertThat(call(get("/api/v1/collections/"+id),null,null).json.path("versions").size()).isEqualTo(1);
        var report=call(post("/api/v1/reports"),other,Map.of("targetType","VERSION","targetId",published.path("id").asText(),"reason","Fixture report"));
        assertThat(report.status).as(report.response.text).isEqualTo(200);
        assertThat(call(get("/api/v1/me/reports"),owner,null).json.path("totalElements").asInt()).isZero();
        assertThat(call(post("/api/v1/admin/reports/"+report.json.path("id").asText()+"/resolve"),admin,Map.of("status","RESOLVED","note","Reporter-visible resolution")).status).isEqualTo(200);
        assertThat(call(get("/api/v1/me/reports"),other,null).json.at("/items/0/resolution").asText()).isEqualTo("Reporter-visible resolution");
        call(post("/api/v1/admin/versions/"+published.path("id").asText()+"/withdraw"),admin,Map.of("note","Fixture withdrawn"));
        assertThat(call(get("/api/v1/collections/"+id),null,null).json.path("versions").size()).isZero();
    }
    @Test void passwordChangeRevokesAllTokensAndAdminCanDisableUsers() throws Exception {
        var owner=user(false);var admin=user(true);
        assertThat(call(post("/api/v1/auth/change-password"),owner,Map.of("currentPassword","test-password-12345","newPassword","new-test-password-12345")).status).isEqualTo(200);
        assertThat(call(get("/api/v1/auth/me"),owner,null).status).isEqualTo(401);
        var login=call(post("/api/v1/auth/login"),null,Map.of("login",owner.login,"password","new-test-password-12345"));assertThat(login.status).isEqualTo(200);
        assertThat(call(post("/api/v1/admin/users/"+owner.id+"/disable"),admin,Map.of("disabled",true,"note","Fixture disabled")).status).isEqualTo(200);
        assertThat(call(post("/api/v1/auth/login"),null,Map.of("login",owner.login,"password","new-test-password-12345")).status).isEqualTo(401);
        assertThat(call(post("/api/v1/admin/users/"+admin.id+"/disable"),admin,Map.of("disabled",true,"note","Cannot disable admin")).status).isEqualTo(400);
    }
    @Test void registryKindFilterCountsAndPaginatesTheFilteredCatalog() throws Exception {
        var owner=user(false);var admin=user(true);String tag="filter-"+suffix();
        for (String kind:List.of("HOSTED","EXTERNAL_INDEX","ADAPTED")) {
            var definition=spec("WRITING","HUMAN_PAIRWISE","TEXT");
            definition.put("kind",kind);definition.put("sourceUrl","https://example.org/fixture");definition.put("sourceRevision","fixture-v1");
            definition.putArray("tags").add(tag);
            publish(owner,admin,createVersion(owner,definition));
        }
        var all=call(get("/api/v1/benchmarks").param("tag",tag).param("size","1"),null,null);
        assertThat(all.json.path("totalElements").asInt()).isEqualTo(3);
        for (String kind:List.of("HOSTED","EXTERNAL_INDEX","ADAPTED")) {
            var filtered=call(get("/api/v1/benchmarks").param("tag",tag).param("kind",kind).param("size","1"),null,null);
            assertThat(filtered.status).as(filtered.response.text).isEqualTo(200);
            assertThat(filtered.json.path("totalElements").asInt()).isEqualTo(1);
            assertThat(filtered.json.at("/items/0/kind").asText()).isEqualTo(kind);
            assertThat(call(get("/api/v1/benchmarks").param("tag",tag).param("kind",kind).param("size","1").param("page","1"),null,null).json.path("items").size()).isZero();
        }
        assertThat(call(get("/api/v1/benchmarks").param("kind","UNKNOWN"),null,null).status).isEqualTo(400);
    }
    @Test void tiedTimestampsHaveOneLatestVersionAndStableSubmissionPages() throws Exception {
        var owner=user(false);var admin=user(true);var participant=user(false);
        String tag="tie-"+suffix();var definition=spec("WRITING","HUMAN_PAIRWISE","TEXT");
        definition.putArray("tags").add(tag);
        var first=publish(owner,admin,createVersion(owner,definition));
        var secondDraft=call(post("/api/v1/benchmarks/"+first.path("slug").asText()+"/versions"),owner,Map.of("number","2.0.0","spec",definition));
        assertThat(secondDraft.status).isEqualTo(201);
        var second=publish(owner,admin,secondDraft.json);
        var timestamp=java.sql.Timestamp.from(Instant.parse("2026-01-01T00:00:00Z"));
        db.jdbc.update("update benchmark_versions set published_at=?,created_at=? where benchmark_id=?",timestamp,timestamp,first.path("benchmarkId").asText());
        var expected=first.path("id").asText().compareTo(second.path("id").asText())>0?first:second;
        var catalog=call(get("/api/v1/benchmarks").param("tag",tag),null,null);
        assertThat(catalog.json.path("totalElements").asInt()).isEqualTo(1);
        assertThat(catalog.json.at("/items/0/versionId")).isEqualTo(expected.path("id"));
        var latest=call(get("/b/"+first.path("slug").asText()),null,null);
        assertThat(latest.status).isEqualTo(302);
        assertThat(latest.response.headers.get("location")).isEqualTo(expected.path("fixedUrl").asText());
        assertThat(call(get("/api/v1/me/versions").param("size","1"),owner,null).json.at("/items/0/id")).isEqualTo(expected.path("id"));
        var one=submit(participant,expected,"Synthetic first answer",null);
        var two=submit(participant,expected,"Synthetic second answer",null);
        db.jdbc.update("update submissions set sealed_at=?,created_at=? where version_id=?",timestamp,timestamp,expected.path("id").asText());
        var ids=new ArrayList<>(List.of(one.path("id").asText(),two.path("id").asText()));ids.sort(Comparator.reverseOrder());
        String path="/api/v1/versions/"+expected.path("id").asText()+"/submissions";
        assertThat(call(get(path).param("size","1"),null,null).json.at("/items/0/id").asText()).isEqualTo(ids.get(0));
        assertThat(call(get(path).param("size","1").param("page","1"),null,null).json.at("/items/0/id").asText()).isEqualTo(ids.get(1));
        assertThat(call(get(path).param("page","10001"),null,null).status).isEqualTo(400);
    }
    @Test void structuredMathChecksUnitsFractionsAndKeepsKeysPrivate() throws Exception {
        var author=user(false);var admin=user(true);var participant=user(false);
        var draft=createVersion(author,spec("MATH","MATH_STRUCTURED","TEXT"));String id=draft.path("id").asText();
        var config=Map.of("kind","MATH_STRUCTURED","timeoutSeconds",1,"memoryMiB",64,"cases",List.of(),"questions",List.of(
            Map.of("id","fraction","type","RATIONAL","expected","2/4","unit","","absoluteTolerance","0","relativeTolerance","0","weight",1),
            Map.of("id","distance","type","DECIMAL","expected","1.25","unit","m","absoluteTolerance","0.01","relativeTolerance","0","weight",1)));
        assertThat(call(put("/api/v1/versions/"+id+"/grader"),author,config).status).isEqualTo(200);
        var v=publish(author,admin,draft);
        assertThat(call(get("/api/v1/versions/"+id+"/grader/private"),null,null).status).isEqualTo(401);
        assertThat(call(get("/api/v1/versions/"+id+"/grader/private"),participant,null).status).isEqualTo(403);
        String manifest=call(get(v.path("manifestUrl").asText().replace("http://localhost:18080","")),null,null).response.text;
        assertThat(manifest).contains("MATH_STRUCTURED").doesNotContain("2/4","\"expected\"");
        var submission=submit(participant,v,"{\"fraction\":{\"answer\":\"1/2\",\"unit\":\"\"},\"distance\":{\"answer\":\"1.255\",\"unit\":\"m\"}}",null);
        var evaluated=call(get("/api/v1/submissions/"+submission.path("id").asText()+"/evaluations"),null,null);
        assertThat(evaluated.json.at("/0/score").asDouble()).isEqualTo(100);
        var wrong=submit(participant,v,"{\"fraction\":{\"answer\":\"1/2\",\"unit\":\"\"},\"distance\":{\"answer\":\"1.25\",\"unit\":\"cm\"}}",null);
        assertThat(call(get("/api/v1/submissions/"+wrong.path("id").asText()+"/evaluations"),null,null).json.at("/0/score").asDouble()).isEqualTo(50);
        assertThat(call(put("/api/v1/versions/"+id+"/grader"),author,config).status).isEqualTo(409);
    }
    private JsonNode codeVersion(User author,User admin,boolean http) throws Exception {
        var s=spec(http?"BACKEND":"ALGORITHM",http?"HTTP_TESTS":"HIDDEN_TESTS","FILES");((ArrayNode)s.at("/output/requiredFiles")).add("main.py");
        var d=createVersion(author,s);var cases=http?List.of(Map.of("input","","expected","ok","path","/status","method","GET","statusCode",200)):List.of(Map.of("input","hidden input\n","expected","hidden answer\n"));
        var r=call(put("/api/v1/versions/"+d.path("id").asText()+"/grader"),author,Map.of("kind",http?"HTTP_TESTS":"HIDDEN_TESTS","runtime","PYTHON_312_V1","timeoutSeconds",2,"memoryMiB",128,"questions",List.of(),"cases",cases));
        assertThat(r.status).as(r.response.text).isEqualTo(200);return publish(author,admin,d);
    }
    private JsonNode codeSubmission(User user,JsonNode version) throws Exception {
        var asset=upload(user,"code.zip",zip(Map.of("main.py","print('fixture')".getBytes(StandardCharsets.UTF_8))),"SUBMISSION");
        return submit(user,version,null,asset.json.path("id").asText());
    }
    @Test void jobLeaseResultsAreIdempotentAndCannotUpgradeUploaderProvenance() throws Exception {
        var author=user(false);var admin=user(true);var participant=user(false);var v=codeVersion(author,admin,false);var s=codeSubmission(participant,v);
        assertThat(s.path("evaluationStatus").asText()).isEqualTo("QUEUED");
        var registered=call(post("/api/v1/admin/workers"),admin,Map.of("name","fixture-"+suffix(),"profile","PYTHON_312_V1"));String token=registered.json.path("token").asText();
        var claim=call(post("/internal/worker/claim").header("X-Worker-Key",token),null,Map.of());assertThat(claim.status).as(claim.response.text).isEqualTo(200);
        String job=claim.json.at("/job/jobId").asText(),lease=claim.json.at("/job/leaseToken").asText();
        assertThat(claim.json.at("/job/config/cases/0/expected").asText()).isEqualTo("hidden answer\n");
        assertThat(call(get("/api/v1/jobs/"+job),author,null).status).isEqualTo(403);
        assertThat(call(post("/internal/worker/jobs/"+job+"/heartbeat").header("X-Worker-Key",token).header("X-Lease-Token","bad"),null,Map.of()).status).isEqualTo(403);
        var result=Map.of("outcome","COMPLETED","cases",List.of(Map.of("status","PASSED","wallMilliseconds",50)),"image","python@sha256:"+"a".repeat(64),"isolation","runsc");
        for(int i=0;i<2;i++) assertThat(call(post("/internal/worker/jobs/"+job+"/complete").header("X-Worker-Key",token).header("X-Lease-Token",lease),null,result).status).isEqualTo(200);
        var es=call(get("/api/v1/submissions/"+s.path("id").asText()+"/evaluations"),null,null);assertThat(es.json.size()).isEqualTo(1);assertThat(es.json.at("/0/score").asInt()).isEqualTo(100);assertThat(es.response.text).doesNotContain("hidden answer","hidden input");
        assertThat(call(get("/api/v1/submissions/"+s.path("id").asText()),null,null).json.path("provenance").asText()).isEqualTo("SELF_REPORTED");
    }
    @Test void expiredLeasesCannotCompleteAfterReclaimAndCancellationStopsResults() throws Exception {
        var author=user(false);var admin=user(true);var participant=user(false);var v=codeVersion(author,admin,true);codeSubmission(participant,v);
        var registered=call(post("/api/v1/admin/workers"),admin,Map.of("name","fixture-"+suffix(),"profile","PYTHON_312_V1"));String token=registered.json.path("token").asText();
        var first=call(post("/internal/worker/claim").header("X-Worker-Key",token),null,Map.of()).json.path("job");String job=first.path("jobId").asText();
        db.jdbc.update("update execution_jobs set lease_until=UTC_TIMESTAMP()-interval 1 second where id=?",job);execution.recover();
        var second=call(post("/internal/worker/claim").header("X-Worker-Key",token),null,Map.of()).json.path("job");assertThat(second.path("attempt").asInt()).isEqualTo(2);
        var result=Map.of("outcome","COMPLETED","cases",List.of(Map.of("status","WRONG_ANSWER","wallMilliseconds",20)),"image","python@sha256:"+"a".repeat(64),"isolation","runsc");
        assertThat(call(post("/internal/worker/jobs/"+job+"/complete").header("X-Worker-Key",token).header("X-Lease-Token",first.path("leaseToken").asText()),null,result).status).isEqualTo(403);
        assertThat(call(post("/api/v1/jobs/"+job+"/cancel"),participant,null).status).isEqualTo(200);
        assertThat(call(post("/internal/worker/jobs/"+job+"/complete").header("X-Worker-Key",token).header("X-Lease-Token",second.path("leaseToken").asText()),null,result).status).isEqualTo(409);
    }
    @Test void leasedJobsRejectDownloadsHeartbeatsAndResultsAfterModeration() throws Exception {
        var author=user(false);var admin=user(true);var participant=user(false);
        var registered=call(post("/api/v1/admin/workers"),admin,Map.of("name","visibility-fixture-"+suffix(),"profile","PYTHON_312_V1"));
        String token=registered.json.path("token").asText();
        for(String change:List.of("HIDDEN","WITHDRAWN","DISABLED")) {
            var version=codeVersion(author,admin,false);var artifact=codeSubmission(participant,version);
            var claim=call(post("/internal/worker/claim").header("X-Worker-Key",token),null,Map.of()).json.path("job");
            String job=claim.path("jobId").asText(),lease=claim.path("leaseToken").asText();
            assertThat(job).isNotBlank();
            assertThat(call(get("/internal/worker/jobs/"+job+"/asset").header("X-Worker-Key",token).header("X-Lease-Token",lease),null,null).status).isEqualTo(200);
            if(change.equals("HIDDEN"))
                assertThat(call(post("/api/v1/admin/submissions/"+artifact.path("id").asText()+"/hide"),admin,Map.of("note","Synthetic moderation fixture")).status).isEqualTo(204);
            else if(change.equals("WITHDRAWN"))
                assertThat(call(post("/api/v1/admin/versions/"+version.path("id").asText()+"/withdraw"),admin,Map.of("note","Synthetic withdrawal fixture")).status).isEqualTo(204);
            else db.jdbc.update("update benchmarks set active=false where id=?",version.path("benchmarkId").asText());
            assertThat(call(get("/internal/worker/jobs/"+job+"/asset").header("X-Worker-Key",token).header("X-Lease-Token",lease),null,null).status).isEqualTo(409);
            assertThat(call(post("/internal/worker/jobs/"+job+"/heartbeat").header("X-Worker-Key",token).header("X-Lease-Token",lease),null,Map.of()).status).isEqualTo(409);
            var result=Map.of("outcome","COMPLETED","cases",List.of(Map.of("status","PASSED","wallMilliseconds",1)),"image","python@sha256:"+"a".repeat(64),"isolation","runsc");
            assertThat(call(post("/internal/worker/jobs/"+job+"/complete").header("X-Worker-Key",token).header("X-Lease-Token",lease),null,result).status).isEqualTo(409);
            execution.recover();
            var state=call(get("/api/v1/jobs/"+job),participant,null).json;
            assertThat(state.path("status").asText()).isEqualTo("CANCELLED");
            assertThat(state.path("failureCode").asText()).isEqualTo("WITHDRAWN");
            assertThat(state.at("/attempts/0/outcome").asText()).isEqualTo("WITHDRAWN");
            assertThat(db.jdbc.queryForObject("select count(*) from evaluations where submission_id=?",Integer.class,artifact.path("id").asText())).isZero();
        }
    }
    @Test void disabledBenchmarkCannotBeClaimedAndQueuedJobIsCancelled() throws Exception {
        var author=user(false);var admin=user(true);var participant=user(false);
        var version=codeVersion(author,admin,false);var artifact=codeSubmission(participant,version);
        db.jdbc.update("update benchmarks set active=false where id=?",version.path("benchmarkId").asText());
        var registered=call(post("/api/v1/admin/workers"),admin,Map.of("name","disabled-fixture-"+suffix(),"profile","PYTHON_312_V1"));
        var claim=call(post("/internal/worker/claim").header("X-Worker-Key",registered.json.path("token").asText()),null,Map.of());
        assertThat(claim.json.path("job").isNull()).isTrue();
        execution.recover();
        var row=db.one("select status,attempt,failure_code from execution_jobs where submission_id=?",artifact.path("id").asText());
        assertThat(row.get("status")).isEqualTo("CANCELLED");
        assertThat(((Number)row.get("attempt")).intValue()).isZero();
        assertThat(row.get("failure_code")).isEqualTo("WITHDRAWN");
    }
    @Test void researchEvidenceCitationChecksAndReviewCorrectionsAreAppendOnly() throws Exception {
        var author=user(false);var admin=user(true);var participant=user(false);var reviewer=user(false);
        var s=spec("RESEARCH","HUMAN_RUBRIC","TEXT");((ObjectNode)s.path("permissions")).put("network",true);
        ((ArrayNode)s.at("/evaluation/criteria")).addObject().put("id","evidence").put("label","Evidence").put("description","Source-backed assertions").put("weight",100);
        var v=publish(author,admin,createVersion(author,s));var artifact=submit(participant,v,"Research fixture text",null);String id=artifact.path("id").asText();
        var evidence=Map.of("track","LIVE_WEB","sources",List.of(Map.of("id","source1","title","Fixture source","url","https://example.org/material","accessedAt",Instant.now().toString(),"quotation","Quoted fixture evidence")),"claims",List.of(Map.of("id","claim1","statement","Fixture conclusion","sourceIds",List.of("source1"),"reasoning","Fixture evidence linkage")));
        assertThat(call(post("/api/v1/submissions/"+id+"/evidence"),participant,evidence).status).isEqualTo(200);
        assertThat(call(post("/api/v1/submissions/"+id+"/evidence"),participant,evidence).status).isEqualTo(409);
        var review=Map.of("status","COMPLETED","ratings",Map.of("evidence",Map.of("score",80,"evidence","Quote and reasoning reviewed")),"note","Fixture review");
        assertThat(call(post("/api/v1/submissions/"+id+"/reviews"),reviewer,review).status).isEqualTo(403);
        assertThat(call(post("/api/v1/admin/review-assignments"),admin,Map.of("submissionId",id,"reviewerId",reviewer.id,"dueAt",Instant.now().plusSeconds(86400).toString())).status).isEqualTo(200);
        var first=call(post("/api/v1/submissions/"+id+"/reviews"),reviewer,review);assertThat(first.status).as(first.response.text).isEqualTo(200);
        assertThat(first.json.path("authoredByMe").asBoolean()).isTrue();
        assertThat(call(get("/api/v1/submissions/"+id+"/evaluations"),reviewer,null).json.at("/0/authoredByMe").asBoolean()).isTrue();
        assertThat(call(get("/api/v1/submissions/"+id+"/evaluations"),null,null).json.at("/0/authoredByMe").asBoolean()).isFalse();
        assertThat(call(get("/api/v1/submissions/"+id+"/evaluations"),admin,null).json.at("/0/authoredByMe").asBoolean()).isFalse();
        assertThat(call(post("/api/v1/evaluations/"+first.json.path("id").asText()+"/corrections"),admin,review).status).isEqualTo(403);
        assertThat(call(post("/api/v1/evaluations/"+first.json.path("id").asText()+"/corrections"),reviewer,Map.of("status","UNVERIFIABLE","ratings",Map.of(),"note","Evidence insufficient after correction")).status).isEqualTo(200);
        var history=call(get("/api/v1/submissions/"+id+"/evaluations"),null,null);assertThat(history.json.size()).isEqualTo(2);assertThat(history.json.at("/0/current").asBoolean()).isFalse();assertThat(history.json.at("/1/score").isNull()).isTrue();
        var check=call(post("/api/v1/submissions/"+id+"/citation-checks"),reviewer,Map.of("sourceId","source1","verdict","UNVERIFIABLE","evidence","Fixture; no network fetch performed"));assertThat(check.status).as(check.response.text).isEqualTo(200);
        assertThat(call(get("/api/v1/submissions/"+id+"/evidence"),null,null).json.path("checks").size()).isEqualTo(1);
    }
    @Test void suitesFreezeVersionsAndDoNotInventModelScores() throws Exception {
        var owner=user(false);var admin=user(true);var v=publish(owner,admin,createVersion(owner,spec("WRITING","HUMAN_PAIRWISE","TEXT")));
        var model=call(post("/api/v1/admin/models"),admin,Map.of("provider","fixture","modelKey","fixture-model","displayName","Fixture only","revision",suffix()));assertThat(model.status).as(model.response.text).isEqualTo(200);
        assertThat(call(get("/api/v1/models"),null,null).status).isEqualTo(200);
        var draft=call(post("/api/v1/admin/suites"),admin,Map.of("slug","suite-"+suffix(),"number","1.0.0","title","Fixture suite","members",List.of(Map.of("versionId",v.path("id").asText(),"weight",1)),"minimumRuns",3));String id=draft.json.path("id").asText();assertThat(draft.status).isEqualTo(200);
        assertThat(call(get("/api/v1/suites/"+id),owner,null).status).isEqualTo(404);
        var published=call(post("/api/v1/admin/suites/"+id+"/publish"),admin,null);assertThat(published.status).as(published.response.text).isEqualTo(200);assertThat(published.json.path("definitionHash").asText()).hasSize(64);
        assertThat(call(post("/api/v1/admin/suites/"+id+"/publish"),admin,null).status).isEqualTo(409);
        assertThat(call(get("/api/v1/suites/"+id+"/leaderboard"),null,null).json.path("entries").size()).isZero();
    }
    @Test void rateLimitStateIsSharedAcrossServiceInstances() {
        String key="shared-fixture-"+suffix();var first=new RequestLimits(db);var second=new RequestLimits(db);
        first.check(key,2);second.check(key,2);
        assertThatThrownBy(()->first.check(key,2)).isInstanceOf(io.openbenchhub.common.ApiException.class).satisfies(ex->assertThat(((io.openbenchhub.common.ApiException)ex).status.value()).isEqualTo(429));
    }
}
