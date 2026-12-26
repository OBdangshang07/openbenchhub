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
class RegistryIntegrationTest {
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

    @Test void publishesImmutableCanonicalVersionsAndProtectsDrafts() throws Exception {
        var author = user(false); var outsider = user(false); var admin = user(true);
        var draft = createVersion(author, spec("WRITING", "HUMAN_PAIRWISE", "TEXT")); String id = draft.path("id").asText();
        assertThat(call(get("/api/v1/versions/" + id), null, null).status).isEqualTo(404);
        assertThat(call(post("/api/v1/admin/versions/" + id + "/review"), outsider, Map.of("approve", true, "note", "bad")).status).isEqualTo(403);
        assertThat(call(put("/api/v1/versions/" + id), outsider, Map.of("expectedRevision", 0, "spec", draft.path("spec"))).status).isEqualTo(403);
        var published = publish(author, admin, draft); String path = "/b/" + published.path("slug").asText() + "/versions/1.0.0";
        var manifest = call(get(path + "/benchmark.json"), null, null);
        assertThat(manifest.status).isEqualTo(200);
        assertThat(Json.hash(manifest.response.text)).isEqualTo(published.path("manifestHash").asText());
        assertThat(manifest.json.path("runnable").asBoolean()).isTrue();
        assertThat(call(get(path + "/agent.md"), null, null).response.text).contains(id, published.path("manifestHash").asText());
        assertThat(call(put("/api/v1/versions/" + id), author, Map.of("expectedRevision", published.path("revision").asLong(), "spec", draft.path("spec"))).status).isEqualTo(409);
        var next = call(post("/api/v1/benchmarks/" + published.path("slug").asText() + "/versions"), author,
            Map.of("number", "1.1.0", "spec", spec("WRITING", "HUMAN_PAIRWISE", "TEXT")));
        publish(author, admin, next.json);
        assertThat(call(get(path + "/benchmark.json"), null, null).response.text).isEqualTo(manifest.response.text);
        var listing = call(get("/api/v1/benchmarks").param("q", published.path("slug").asText()), null, null);
        assertThat(listing.status).as(listing.response.text).isEqualTo(200);
        assertThat(listing.json.path("totalElements").asInt()).isEqualTo(1);
        assertThat(listing.json.at("/items/0/number").asText()).isEqualTo("1.1.0");
    }

    @Test void idempotencyOwnershipAndProvenanceCannotBeBypassed() throws Exception {
        var owner = user(false); var outsider = user(false); var admin = user(true);
        var version = publish(owner, admin, createVersion(owner, spec("WRITING", "HUMAN_PAIRWISE", "TEXT")));
        String url = "/api/v1/versions/" + version.path("id").asText() + "/submissions"; String key = "request-" + suffix();
        var body = new LinkedHashMap<String, Object>(); body.put("manifestHash", version.path("manifestHash").asText()); body.put("run", run()); body.put("textContent", "A fixture story.");
        var first = call(post(url).header("Idempotency-Key", key), owner, body); assertThat(first.status).as(first.response.text).isEqualTo(201);
        var again = call(post(url).header("Idempotency-Key", key), owner, body); assertThat(again.json.path("id")).isEqualTo(first.json.path("id"));
        String id = first.json.path("id").asText();
        assertThat(call(get("/api/v1/submissions/" + id), null, null).status).isEqualTo(404);
        assertThat(call(post("/api/v1/submissions/" + id + "/seal"), outsider, null).status).isEqualTo(403);
        body.put("textContent", "Changed content"); assertThat(call(post(url).header("Idempotency-Key", key), owner, body).status).isEqualTo(409);
        body.put("provenance", "VERIFIED"); assertThat(call(post(url).header("Idempotency-Key", "another-" + suffix()), owner, body).status).isEqualTo(400);
        var sealed = call(post("/api/v1/submissions/" + id + "/seal"), owner, null);
        assertThat(sealed.json.path("provenance").asText()).isEqualTo("SELF_REPORTED");
        assertThat(sealed.json.path("leaderboardEligibility").asText()).isEqualTo("COMMUNITY_ONLY");
        assertThat(sealed.json.path("contentHash").asText()).hasSize(64);
        assertThat(call(post("/api/v1/submissions/" + id + "/seal"), owner, null).json.path("contentHash")).isEqualTo(sealed.json.path("contentHash"));
        assertThat(call(get("/api/v1/submissions/" + id), null, null).status).isEqualTo(200);
        assertThat(call(post("/api/v1/admin/submissions/" + id + "/hide"), admin, Map.of("note", "Moderation fixture")).status).isEqualTo(204);
        assertThat(call(get("/api/v1/submissions/" + id), null, null).status).isEqualTo(404);
    }

    @Test void numericEvaluatorKeepsAnswerPrivateAndDoesNotExecuteExpressions() throws Exception {
        var author = user(false); var admin = user(true); var participant = user(false);
        var draft = createVersion(author, spec("MATH", "NUMERIC_EXACT", "TEXT")); String id = draft.path("id").asText();
        assertThat(call(post("/api/v1/versions/" + id + "/request-review"), author, null).status).isEqualTo(400);
        var key = Map.of("expected", "42", "absoluteTolerance", "0.1", "relativeTolerance", "0");
        assertThat(call(put("/api/v1/versions/" + id + "/numeric-key"), author, key).status).isEqualTo(200);
        var published = publish(author, admin, draft);
        var manifest = call(get("/b/" + published.path("slug").asText() + "/versions/1.0.0/benchmark.json"), null, null);
        assertThat(manifest.response.text).doesNotContain("\"expected\":", "\"nonce\":", "answerKeyJson");
        assertThat(manifest.json.at("/numericRule/absoluteTolerance").asText()).isEqualTo("0.1");
        assertThat(call(get("/api/v1/versions/" + id + "/numeric-key"), null, null).status).isEqualTo(401);
        assertThat(call(get("/api/v1/versions/" + id + "/numeric-key"), participant, null).status).isEqualTo(403);
        assertThat(call(get("/api/v1/versions/" + id + "/numeric-key"), admin, null).json.path("expected").asText()).isEqualTo("42");
        assertThat(call(put("/api/v1/versions/" + id + "/numeric-key"), author, key).status).isEqualTo(409);
        var good = submit(participant, published, "42.05", null);
        var scored = call(get("/api/v1/submissions/" + good.path("id").asText() + "/evaluations"), null, null);
        assertThat(scored.json.get(0).path("score").decimalValue()).isEqualByComparingTo("100");
        var bad = submit(participant, published, "41.89", null);
        var rejected = call(get("/api/v1/submissions/" + bad.path("id").asText() + "/evaluations"), null, null);
        assertThat(rejected.json.get(0).path("score").decimalValue()).isEqualByComparingTo("0");
        var expression = submit(participant, published, "6*7; read-secret", null);
        assertThat(call(get("/api/v1/submissions/" + expression.path("id").asText() + "/evaluations"), null, null).json.get(0).path("status").asText()).isEqualTo("INVALID_OUTPUT");
        call(post("/api/v1/submissions/" + good.path("id").asText() + "/seal"), participant, null);
        assertThat(call(get("/api/v1/submissions/" + good.path("id").asText() + "/evaluations"), null, null).json.size()).isEqualTo(1);
    }

    @Test void uploadedResourcesStayPrivateUntilPublicationAndIntegrityIsChecked() throws Exception {
        var author = user(false); var outsider = user(false); var admin = user(true);
        var uploaded = upload(author, "material.txt", "Research material".getBytes(StandardCharsets.UTF_8), "RESOURCE");
        assertThat(uploaded.status).as(uploaded.response.text).isEqualTo(201); String assetId = uploaded.json.path("id").asText();
        assertThat(call(get("/api/v1/assets/" + assetId + "/download"), null, null).status).isEqualTo(404);
        var s = spec("RESEARCH", "HUMAN_PAIRWISE", "TEXT"); ((ArrayNode)s.path("resourceIds")).add(assetId);
        var badOwner = call(post("/api/v1/benchmarks"), outsider, Map.of("slug", "other-" + suffix(), "number", "1.0.0", "spec", s));
        assertThat(badOwner.status).isEqualTo(403);
        var version = publish(author, admin, createVersion(author, s));
        var publicAsset = call(get("/api/v1/assets/" + assetId + "/download"), null, null);
        assertThat(publicAsset.status).isEqualTo(200);
        assertThat(publicAsset.response.headers.get("content-disposition")).startsWith("attachment");
        assertThat(publicAsset.response.headers.get("content-security-policy")).contains("sandbox");
        assertThat(call(post("/api/v1/admin/versions/" + version.path("id").asText() + "/withdraw"), admin, Map.of("note", "Withdrawal fixture")).status).isEqualTo(204);
        assertThat(call(get("/api/v1/assets/" + assetId + "/download"), null, null).status).isEqualTo(404);
        var altered = upload(author, "tamper.txt", "Original".getBytes(StandardCharsets.UTF_8), "RESOURCE"); String changed = altered.json.path("id").asText();
        Files.writeString(storage.blob(changed), "Tampered");
        var invalid = spec("RESEARCH", "HUMAN_PAIRWISE", "TEXT"); ((ArrayNode)invalid.path("resourceIds")).add(changed);
        assertThat(call(post("/api/v1/benchmarks"), author, Map.of("slug", "tamper-" + suffix(), "number", "1.0.0", "spec", invalid)).status).isEqualTo(409);
    }

    @Test void archiveTraversalCollisionsAndExpansionAreRejected() throws Exception {
        var owner = user(false);
        assertThat(upload(owner, "bad.zip", zip(Map.of("../escape.txt", new byte[]{1})), "SUBMISSION").status).isEqualTo(400);
        assertThat(upload(owner, "bad.zip", zip(Map.of("/absolute.txt", new byte[]{1})), "SUBMISSION").status).isEqualTo(400);
        assertThat(upload(owner, "bad.zip", zip(Map.of("X.txt", new byte[]{1}, "x.txt", new byte[]{2})), "SUBMISSION").status).isEqualTo(400);
        assertThat(upload(owner, "bad.zip", "not a zip".getBytes(StandardCharsets.UTF_8), "SUBMISSION").status).isEqualTo(400);
        assertThat(upload(owner, "bomb.zip", zip(Map.of("large.txt", new byte[51 * 1024 * 1024])), "SUBMISSION").status).isEqualTo(400);
        var tooMany = new LinkedHashMap<String, byte[]>(); for (int i = 0; i < 257; i++) tooMany.put("a" + i + ".txt", new byte[]{1});
        assertThat(upload(owner, "many.zip", zip(tooMany), "SUBMISSION").status).isEqualTo(400);
    }

    @Test void staticPreviewRequiresSealedPublicArtifactAndProxySecret() throws Exception {
        var author = user(false); var admin = user(true); var participant = user(false);
        var version = publish(author, admin, createVersion(author, spec("FRONTEND", "HUMAN_PAIRWISE", "STATIC_SITE")));
        var uploaded = upload(participant, "site.zip", zip(Map.of("index.html", "<h1>Fixture</h1><script>window.fixture=true</script>".getBytes(StandardCharsets.UTF_8), "style.css", "h1{color:red}".getBytes(StandardCharsets.UTF_8))), "SUBMISSION");
        assertThat(uploaded.status).as(uploaded.response.text).isEqualTo(201);
        var submitted = submit(participant, version, null, uploaded.json.path("id").asText()); String id = submitted.path("id").asText();
        String url = "/internal/preview/submissions/" + id + "/site/index.html";
        assertThat(call(get(url), null, null).status).isEqualTo(404);
        var preview = call(get(url).header("X-Preview-Key", "integration-test-only-preview-secret-32-characters"), null, null);
        assertThat(preview.status).as(preview.response.text).isEqualTo(200);
        assertThat(preview.response.headers.get("content-security-policy")).contains("sandbox allow-scripts", "worker-src blob:", "https://cdnjs.cloudflare.com", "/submissions/"+id+"/site/")
            .doesNotContain("allow-same-origin", "'unsafe-eval'", "connect-src *", "worker-src 'self'");
        call(post("/api/v1/admin/submissions/" + id + "/hide"), admin, Map.of("note", "Hide preview fixture"));
        assertThat(call(get(url).header("X-Preview-Key", "integration-test-only-preview-secret-32-characters"), null, null).status).isEqualTo(404);
    }

    @Test void originalProjectArchiveKeepsBytesAndFindsUnicodeEntryWithoutServingPrivateFiles() throws Exception {
        var author=user(false);var admin=user(true);
        var data=zip(Map.of("维港 原产出/index.html","<script src='场景.js'></script>".getBytes(StandardCharsets.UTF_8),
            "维港 原产出/场景.js","window.fixture=true".getBytes(StandardCharsets.UTF_8),
            "维港 原产出/serve.ps1","local server script fixture".getBytes(),
            "维港 原产出/README.md","fixture readme".getBytes(),
            "维港 原产出/.git/config.json","{\"private\":true}".getBytes()));
        var uploaded=upload(author,"原始作品.zip",data,"SUBMISSION");assertThat(uploaded.status).as(uploaded.response.text).isEqualTo(201);
        assertThat(uploaded.json.path("staticSite").asBoolean()).isTrue();
        assertThat(uploaded.json.at("/preview/entrypoint").asText()).isEqualTo("维港 原产出/index.html");
        String aid=uploaded.json.path("id").asText();assertThat(Files.readAllBytes(storage.blob(aid))).isEqualTo(data);
        var version=publish(author,admin,createVersion(author,spec("FRONTEND","HUMAN_PAIRWISE","STATIC_SITE")));
        String sid=submit(author,version,null,aid).path("id").asText();
        String prefix="/internal/preview/submissions/"+sid+"/site/";
        var entry=call(get(prefix+"index.html").header("X-Preview-Key","integration-test-only-preview-secret-32-characters"),null,null);
        assertThat(entry.status).isEqualTo(302);
        assertThat(entry.response.headers.get("location")).startsWith("/submissions/"+sid+"/site/").contains("%E7%BB%B4");
        String encoded=org.springframework.web.util.UriUtils.encodePath("维港 原产出/场景.js",StandardCharsets.UTF_8);
        var js=call(get(java.net.URI.create(prefix+encoded)).header("X-Preview-Key","integration-test-only-preview-secret-32-characters"),null,null);
        assertThat(js.status).as(js.response.text).isEqualTo(200);assertThat(js.response.text).contains("window.fixture");
        for(String path:List.of("维港 原产出/serve.ps1","维港 原产出/.git/config.json"))
            assertThat(call(get(java.net.URI.create(prefix+org.springframework.web.util.UriUtils.encodePath(path,StandardCharsets.UTF_8))).header("X-Preview-Key","integration-test-only-preview-secret-32-characters"),null,null).status).isEqualTo(404);
        assertThat(Files.readAllBytes(storage.blob(aid))).isEqualTo(data);
    }

    @Test void compiledDocsAreDetectedAheadOfUnbuiltSourceAndMissingBuildHasClearStatus() throws Exception {
        var owner=user(false);
        var result=upload(owner,"original.zip",zip(Map.of("project/docs/index.html","<script src='app.js'></script>".getBytes(),"project/docs/app.js","window.fixture=true".getBytes(),
            "project/src/index.html","<script type='module' src='main.ts'></script>".getBytes(),"project/src/main.ts","const a:number=1".getBytes(),"project/README.md","fixture".getBytes())),"SUBMISSION");
        assertThat(result.status).isEqualTo(201);assertThat(result.json.at("/preview/entrypoint").asText()).isEqualTo("project/docs/index.html");
        var raw=upload(owner,"source.zip",zip(Map.of("index.html","<script type='module' src='main.ts'></script>".getBytes(),"main.ts","const a:number=1".getBytes())),"SUBMISSION");
        assertThat(raw.status).isEqualTo(201);assertThat(raw.json.path("staticSite").asBoolean()).isFalse();assertThat(raw.json.at("/preview/status").asText()).isEqualTo("NEEDS_BUILD");
    }

    @Test void multiplePagesCanBeSelectedWithoutChangingOriginalArchiveAndChoiceBindsIdempotency() throws Exception {
        var owner=user(false);byte[] data=zip(Map.of("a.html","<h1>A</h1>".getBytes(),"b.html","<h1>B</h1>".getBytes()));
        var ambiguous=upload(owner,"pages.zip",data,"SUBMISSION");assertThat(ambiguous.status).isEqualTo(201);
        assertThat(ambiguous.json.at("/preview/status").asText()).isEqualTo("CHOOSE_ENTRY");
        String key="entry-"+suffix();
        var picked=call(multipart("/api/v1/assets").file(new MockMultipartFile("file","pages.zip","application/zip",data)).param("purpose","SUBMISSION").param("entrypoint","b.html").header("Idempotency-Key",key),owner,null);
        assertThat(picked.status).isEqualTo(201);assertThat(picked.json.at("/preview/entrypoint").asText()).isEqualTo("b.html");
        assertThat(picked.json.path("sha256").asText()).isEqualTo(ambiguous.json.path("sha256").asText());
        var conflict=call(multipart("/api/v1/assets").file(new MockMultipartFile("file","pages.zip","application/zip",data)).param("purpose","SUBMISSION").param("entrypoint","a.html").header("Idempotency-Key",key),owner,null);
        assertThat(conflict.status).isEqualTo(409);
        var invalid=call(multipart("/api/v1/assets").file(new MockMultipartFile("file","pages.zip","application/zip",data)).param("purpose","SUBMISSION").param("entrypoint","../a.html"),owner,null);
        assertThat(invalid.status).isEqualTo(400);
    }

    @Test void unicodePathsStillRejectTraversalEncodedSeparatorsAndNormalisationCollisions() throws Exception {
        var owner=user(false);
        for(String name:List.of("../逃逸.html","作品/../../escape.txt","a\\b.html","a/%2e%2e/b.html","C:/index.html","a/CON.txt","a/../b.js"))
            assertThat(upload(owner,"bad.zip",zip(Map.of(name,new byte[]{1})),"SUBMISSION").status).as(name).isEqualTo(400);
        assertThat(upload(owner,"bad.zip",zip(Map.of("café.txt",new byte[]{1},"cafe\u0301.txt",new byte[]{2})),"SUBMISSION").status).isEqualTo(400);
    }

    @Test void blindVotesHideMetadataPreventDuplicatesAndKeepVotesOwned() throws Exception {
        var author = user(false); var admin = user(true); var a = user(false); var b = user(false); var judge = user(false);
        var version = publish(author, admin, createVersion(author, spec("WRITING", "HUMAN_PAIRWISE", "TEXT")));
        var left = submit(a, version, "The first fixture story.", null); var right = submit(b, version, "The second fixture story.", null);
        String versionId = version.path("id").asText();
        assertThat(call(post("/api/v1/versions/" + versionId + "/pairs?mode=COMMUNITY"), a, null).status).isEqualTo(200);
        var pair = call(post("/api/v1/versions/" + versionId + "/pairs"), judge, null);
        assertThat(pair.status).as(pair.response.text).isEqualTo(200);
        assertThat(pair.response.text).doesNotContain("fixture-model", a.id, b.id, left.path("id").asText(), right.path("id").asText());
        String pairId = pair.json.path("id").asText();
        assertThat(call(post("/api/v1/pairs/" + pairId + "/vote"), a, Map.of("choice", "LEFT")).status).isEqualTo(403);
        assertThat(call(post("/api/v1/pairs/" + pairId + "/vote"), judge, Map.of("choice", "LEFT")).status).isEqualTo(200);
        assertThat(call(post("/api/v1/pairs/" + pairId + "/vote"), judge, Map.of("choice", "LEFT")).status).isEqualTo(200);
        assertThat(call(post("/api/v1/pairs/" + pairId + "/vote"), judge, Map.of("choice", "RIGHT")).status).isEqualTo(409);
        var stats = call(get("/api/v1/versions/" + versionId + "/statistics"), null, null);
        assertThat(stats.json.path("completedVotes").asInt()).isEqualTo(1);
        assertThat(stats.json.path("uniqueVoters").asInt()).isEqualTo(1);
        assertThat(call(post("/api/v1/versions/" + versionId + "/pairs"), judge, null).status).isEqualTo(409);
        var secondJudge = user(false); var expiring = call(post("/api/v1/versions/" + versionId + "/pairs"), secondJudge, null);
        var entity = pairs.findById(expiring.json.path("id").asText()).orElseThrow(); entity.expiresAt = Instant.now().minusSeconds(1); pairs.saveAndFlush(entity);
        assertThat(call(post("/api/v1/pairs/" + entity.id + "/vote"), secondJudge, Map.of("choice", "TIE")).status).isEqualTo(410);
    }

    @Test void rubricReviewsRequireEvidenceAndCannotInventScoresForUnverifiableResults() throws Exception {
        var author = user(false); var admin = user(true); var participant = user(false);
        var s = spec("RESEARCH", "HUMAN_RUBRIC", "TEXT");
        ((ArrayNode)s.at("/evaluation/criteria")).add(mapper.valueToTree(Map.of("id", "evidence", "label", "Evidence", "description", "Claims are supported by sources", "weight", 60)))
            .add(mapper.valueToTree(Map.of("id", "analysis", "label", "Analysis", "description", "Analysis follows from the evidence", "weight", 40)));
        var version = publish(author, admin, createVersion(author, s)); var result = submit(participant, version, "A research fixture with claims and sources.", null);
        String url = "/api/v1/admin/submissions/" + result.path("id").asText() + "/rubric-reviews";
        var input = Map.of("status", "COMPLETED", "ratings", Map.of("evidence", Map.of("score", 80, "evidence", "Claim one is supported by the supplied source."), "analysis", Map.of("score", 50, "evidence", "The conclusion overgeneralizes beyond the source.")), "note", "Human test review");
        assertThat(call(post(url), participant, input).status).isEqualTo(403);
        var scored = call(post(url), admin, input); assertThat(scored.status).as(scored.response.text).isEqualTo(200);
        assertThat(scored.json.path("score").decimalValue()).isEqualByComparingTo("68");
        assertThat(call(post(url), admin, input).status).isEqualTo(409);
        var otherAdmin = user(true);
        var unverifiable = call(post(url), otherAdmin, Map.of("status", "UNVERIFIABLE", "ratings", Map.of(), "note", "Source cannot be retrieved; no score assigned."));
        assertThat(unverifiable.status).as(unverifiable.response.text).isEqualTo(200);
        assertThat(unverifiable.json.path("score").isNull()).isTrue();
    }

    @Test void externalIndexDoesNotPretendToBeRunnableAndTokensCanBeRevoked() throws Exception {
        var author = user(false); var admin = user(true);
        var s = spec("ALGORITHM", "HIDDEN_TESTS", "FILES"); s.put("kind", "EXTERNAL_INDEX").put("prompt", "").put("sourceUrl", "https://example.org/benchmark");
        var version = publish(author, admin, createVersion(author, s));
        var manifest = call(get("/b/" + version.path("slug").asText() + "/versions/1.0.0/benchmark.json"), null, null);
        assertThat(manifest.json.path("runnable").asBoolean()).isFalse();
        assertThat(call(post("/api/v1/versions/" + version.path("id").asText() + "/submissions").header("Idempotency-Key", "external-" + suffix()), author,
            Map.of("manifestHash", version.path("manifestHash").asText(), "run", run())).status).isEqualTo(400);
        assertThat(call(get("/api/v1/catalog"), null, null).json.at("/capabilities/codeExecution/enabled").asBoolean()).isFalse();
        assertThat(call(post("/api/v1/auth/logout"), author, null).status).isEqualTo(204);
        assertThat(call(get("/api/v1/auth/me"), author, null).status).isEqualTo(401);
    }

    @Test void openApiAndCorsProvideARealFrontendContract() throws Exception {
        var schema = call(get("/v3/api-docs"), null, null);
        assertThat(schema.status).as(schema.response.text).isEqualTo(200);
        assertThat(schema.json.path("paths").has("/api/v1/benchmarks")).isTrue();
        String benchmarkRef = schema.json.at("/paths/~1api~1v1~1benchmarks/post/requestBody/content/application~1json/schema/$ref").asText();
        assertThat(schema.json.at(benchmarkRef.substring(1)).path("properties").has("slug")).isTrue();
        assertThat(schema.json.at("/paths/~1api~1v1~1auth~1login/post/security").size()).isZero();
        var security=schema.json.at("/paths/~1api~1v1~1benchmarks/post/security");
        assertThat(security.size()).isEqualTo(2);
        assertThat(security.get(0).has("bearerAuth")).isTrue();
        assertThat(security.get(1).has("browserCookie")).isTrue();
        assertThat(schema.json.at("/paths/~1api~1v1~1auth~1browser~1login/post/security").size()).isZero();
        assertThat(schema.response.text).doesNotContain("/internal/preview/");
        var scoreSchema = schema.json.path("components").path("schemas").path("io.openbenchhub.review.ReviewService.EvaluationView").path("properties").path("score");
        assertThat(scoreSchema.path("nullable").asBoolean() || scoreSchema.path("type").toString().contains("null")).isTrue();
        var allowed = call(options("/api/v1/benchmarks").header("Origin", "http://localhost:3000").header("Access-Control-Request-Method", "POST").header("Access-Control-Request-Headers", "Authorization,Content-Type"), null, null);
        assertThat(allowed.status).isEqualTo(200);
        assertThat(allowed.response.headers.get("access-control-allow-origin")).isEqualTo("http://localhost:3000");
        var denied = call(options("/api/v1/benchmarks").header("Origin", "https://untrusted.example").header("Access-Control-Request-Method", "POST"), null, null);
        assertThat(denied.status).isEqualTo(403);
    }

    @Test void preservesHighPrecisionNumericKeysAcrossCanonicalization() throws Exception {
        var author = user(false); var admin = user(true);
        var draft = createVersion(author, spec("MATH", "NUMERIC_EXACT", "TEXT"));
        String expected = "123456789012345678901234567890.12345678901234567890";
        assertThat(call(put("/api/v1/versions/" + draft.path("id").asText() + "/numeric-key"), author,
            Map.of("expected", expected, "absoluteTolerance", "0", "relativeTolerance", "0")).status).isEqualTo(200);
        var version = publish(author, admin, draft);
        var result = submit(author, version, expected, null);
        var evaluation = call(get("/api/v1/submissions/" + result.path("id").asText() + "/evaluations"), null, null);
        assertThat(evaluation.json.get(0).path("score").decimalValue()).isEqualByComparingTo("100");
        var near = submit(author, version, "123456789012345678901234567890.12345678901234567891", null);
        assertThat(call(get("/api/v1/submissions/" + near.path("id").asText() + "/evaluations"), null, null).json.get(0).path("score").decimalValue()).isEqualByComparingTo("0");
    }

    @Test void concurrentSubmissionRequestsCreateOnlyOneRecord() throws Exception {
        var owner = user(false); var admin = user(true);
        var version = publish(owner, admin, createVersion(owner, spec("WRITING", "HUMAN_PAIRWISE", "TEXT")));
        String endpoint = "/api/v1/versions/" + version.path("id").asText() + "/submissions"; String key = "concurrent-" + suffix();
        var body = Map.of("manifestHash", version.path("manifestHash").asText(), "run", run(), "textContent", "Concurrent fixture");
        List<Result> responses = new ArrayList<>();
        try (var executor = java.util.concurrent.Executors.newFixedThreadPool(4)) {
            var jobs = new ArrayList<java.util.concurrent.Callable<Result>>();
            for (int i = 0; i < 4; i++) jobs.add(() -> call(post(endpoint).header("Idempotency-Key", key), owner, body));
            for (var future : executor.invokeAll(jobs)) responses.add(future.get());
        }
        assertThat(responses).allSatisfy(r -> assertThat(r.status).as(r.response.text).isIn(201, 409));
        var created = responses.stream().filter(r -> r.status == 201).findFirst().orElseThrow();
        String id = created.json.path("id").asText();
        try (var executor = java.util.concurrent.Executors.newFixedThreadPool(4)) {
            var jobs = new ArrayList<java.util.concurrent.Callable<Result>>();
            for (int i = 0; i < 4; i++) jobs.add(() -> call(post("/api/v1/submissions/" + id + "/seal"), owner, null));
            for (var future : executor.invokeAll(jobs)) assertThat(future.get().status).isEqualTo(200);
        }
        assertThat(call(get(endpoint), null, null).json.path("totalElements").asInt()).isEqualTo(1);
    }

    @Test void templateRequiresRealMetadataAndUnknownRoutesKeepHttpSemantics() throws Exception {
        var owner = user(false); var admin = user(true);
        var version = publish(owner, admin, createVersion(owner, spec("WRITING", "HUMAN_PAIRWISE", "TEXT")));
        var result = call(get("/b/" + version.path("slug").asText() + "/versions/1.0.0/result-template.json"), null, null);
        assertThat(result.status).isEqualTo(200);
        assertThat(result.json.path("versionId").asText()).isEqualTo(version.path("id").asText());
        assertThat(result.json.at("/run/model").isNull()).isTrue();
        assertThat(call(get("/api/v1/not-a-route"), owner, null).status).isEqualTo(404);
    }
}
