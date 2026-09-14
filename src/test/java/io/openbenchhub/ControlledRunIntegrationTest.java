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
class ControlledRunIntegrationTest {
    @Autowired io.openbenchhub.controlled.ControlledService controlled;
    @Autowired io.openbenchhub.controlled.ProviderClient providerClient;
    @Autowired io.openbenchhub.common.Db db;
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


    private static final java.util.concurrent.atomic.AtomicInteger calls=new java.util.concurrent.atomic.AtomicInteger();
    private static volatile String responseStatus="completed";
    private static final com.sun.net.httpserver.HttpServer server=server();
    private static com.sun.net.httpserver.HttpServer server(){
        try{
            var server=com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1",0),0);
            server.createContext("/v1/responses",exchange->{
                String body=new String(exchange.getRequestBody().readAllBytes(),StandardCharsets.UTF_8);
                if(!"Bearer local-protocol-fixture-only".equals(exchange.getRequestHeaders().getFirst("Authorization")))throw new AssertionError("Unexpected authentication");
                String response;
                if(exchange.getRequestURI().getPath().endsWith("input_tokens"))response="{\"input_tokens\":20}";
                else{calls.incrementAndGet();if(!body.contains("\"store\":false") || body.contains("\"tools\""))throw new AssertionError("Unexpected provider contract");
                    response="{\"id\":\"fixture-response\",\"model\":\"fixture-model-fixed\",\"service_tier\":\"default\",\"status\":\""+responseStatus+"\",\"usage\":{\"input_tokens\":20,\"output_tokens\":2,\"total_tokens\":22},\"output\":[{\"type\":\"message\",\"role\":\"assistant\",\"content\":[{\"type\":\"output_text\",\"text\":\"42\"}]}]}";
                }
                byte[] bytes=response.getBytes(StandardCharsets.UTF_8);exchange.getResponseHeaders().add("Content-Type","application/json");exchange.sendResponseHeaders(200,bytes.length);exchange.getResponseBody().write(bytes);exchange.close();
            });server.start();return server;
        }catch(Exception ex){throw new IllegalStateException(ex);}
    }
    @org.springframework.test.context.DynamicPropertySource static void properties(org.springframework.test.context.DynamicPropertyRegistry registry){
        registry.add("app.provider.base-url",()->"http://127.0.0.1:"+server.getAddress().getPort()+"/v1");registry.add("app.provider.enabled",()->true);registry.add("app.provider.api-key",()->"local-protocol-fixture-only");registry.add("app.provider.name",()->"fixture");registry.add("app.dispatcher.enabled",()->false);
    }
    @BeforeEach void resetProvider(){calls.set(0);responseStatus="completed";db.jdbc.update("update controlled_run_items set status='CANCELLED' where status in ('QUEUED','RUNNING')");db.jdbc.update("update controlled_runs set status='CANCELLED' where status in ('QUEUED','RUNNING')");}
    private record Setup(User admin,JsonNode suite,JsonNode model,JsonNode harness){}
    private Setup setup(long tokens)throws Exception{
        var author=user(false);var admin=user(true);var draft=createVersion(author,spec("MATH","NUMERIC_EXACT","TEXT"));
        assertThat(call(put("/api/v1/versions/"+draft.path("id").asText()+"/numeric-key"),author,Map.of("expected","42","absoluteTolerance","0","relativeTolerance","0")).status).isEqualTo(200);
        var v=publish(author,admin,draft);
        var model=call(post("/api/v1/admin/models"),admin,Map.of("provider","fixture","modelKey","fixture-model-fixed","displayName","Local protocol fixture","revision",suffix())).json;
        var harness=call(post("/api/v1/admin/harnesses"),admin,Map.of("name","fixture-harness","revision",suffix(),"maxOutputTokens",32,"maxTotalTokens",tokens)).json;
        var suite=call(post("/api/v1/admin/suites"),admin,Map.of("slug","suite-"+suffix(),"number","1.0.0","title","Protocol fixture suite","members",List.of(Map.of("versionId",v.path("id").asText(),"weight",1)),"minimumRuns",3)).json;
        assertThat(call(post("/api/v1/admin/suites/"+suite.path("id").asText()+"/publish"),admin,null).status).isEqualTo(200);return new Setup(admin,suite,model,harness);
    }
    private JsonNode request(Setup setup)throws Exception{
        var result=call(post("/api/v1/admin/controlled-runs").header("Idempotency-Key","controlled-fixture-"+suffix()),setup.admin,Map.of("suiteId",setup.suite.path("id").asText(),"modelId",setup.model.path("id").asText(),"harnessId",setup.harness.path("id").asText()));assertThat(result.status).as(result.response.text).isEqualTo(200);return result.json;
    }
    private void dispatch()throws Exception{
        var work=controlled.claim();assertThat(work).isNotNull();
        try{String prompt=controlled.prompt(work);long input=providerClient.count(work.model().modelKey(),prompt);controlled.reserve(work,input);controlled.success(work,providerClient.generate(work.model().modelKey(),prompt,work.harness().configuration().maxOutputTokens()),1);}
        catch(io.openbenchhub.controlled.ProviderClient.Failure ex){controlled.failure(work,ex.code);}
    }
    @Test void realHttpProtocolFixtureCreatesControlledEvidenceAndUsesAllRuns()throws Exception{
        var setup=setup(1000);
        for(int n=0;n<3;n++){var run=request(setup);dispatch();var result=call(get("/api/v1/controlled-runs/"+run.path("id").asText()),setup.admin,null);assertThat(result.json.path("status").asText()).isEqualTo("COMPLETED");String id=result.json.at("/items/0/submissionId").asText();assertThat(call(get("/api/v1/submissions/"+id),null,null).json.path("provenance").asText()).isEqualTo("PLATFORM_CONTROLLED");}
        assertThat(calls.get()).isEqualTo(3);
        var board=call(get("/api/v1/suites/"+setup.suite.path("id").asText()+"/leaderboard"),null,null);assertThat(board.status).as(board.response.text).isEqualTo(200);assertThat(board.json.at("/entries/0/runs").asInt()).isEqualTo(3);assertThat(board.json.at("/entries/0/meanScore").asDouble()).isEqualTo(100);
        responseStatus="incomplete";var failed=request(setup);dispatch();assertThat(call(get("/api/v1/controlled-runs/"+failed.path("id").asText()),setup.admin,null).json.path("status").asText()).isEqualTo("FAILED");
        var updated=call(get("/api/v1/suites/"+setup.suite.path("id").asText()+"/leaderboard"),null,null);assertThat(updated.json.at("/entries/0/runs").asInt()).isEqualTo(4);assertThat(updated.json.at("/entries/0/meanScore").asDouble()).isEqualTo(75);assertThat(updated.json.at("/entries/0/coverage").asDouble()).isEqualTo(0.75);
    }
    @Test void budgetReservationStopsGenerationAndUncertainRequestsAreNotRetried()throws Exception{
        var setup=setup(10);var run=request(setup);dispatch();assertThat(calls.get()).isZero();var detail=call(get("/api/v1/controlled-runs/"+run.path("id").asText()),setup.admin,null);assertThat(detail.json.at("/items/0/errorCode").asText()).isEqualTo("TOKEN_BUDGET_EXCEEDED");assertThat(controlled.claim()).isNull();
    }
    @Test void stoppedRunRejectsLateResultAndRetainsTokenReservation()throws Exception{
        var setup=setup(1000);var run=request(setup);var work=controlled.claim();controlled.reserve(work,20);
        assertThat(call(post("/api/v1/controlled-runs/"+run.path("id").asText()+"/cancel"),setup.admin,null).status).isEqualTo(200);
        controlled.success(work,new io.openbenchhub.controlled.ProviderClient.Output("42","fixture-late",20,2),1);
        var detail=call(get("/api/v1/controlled-runs/"+run.path("id").asText()),setup.admin,null);assertThat(detail.json.at("/items/0/submissionId").isNull()).isTrue();assertThat(detail.json.at("/items/0/reservedTokens").asLong()).isEqualTo(52);
    }
}
