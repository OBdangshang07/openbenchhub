package io.openbenchhub;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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
class PreviewCompatibilityIntegrationTest {
    @Autowired MockMvc mvc; @Autowired ObjectMapper mapper; @Autowired Db db;
    static final String SECRET="integration-test-only-preview-secret-32-characters";
    private org.springframework.mock.web.MockHttpServletResponse call(MockHttpServletRequestBuilder r,String token,Object body,int status)throws Exception {
        if(token!=null)r.header("Authorization","Bearer "+token);
        r.with(q->{q.setRemoteAddr("preview-test-"+UUID.randomUUID());return q;});
        if(body!=null)r.contentType("application/json").content(mapper.writeValueAsBytes(body));
        var response=mvc.perform(r).andReturn().getResponse();
        assertThat(response.getStatus()).as(response.getContentAsString(StandardCharsets.UTF_8)).isEqualTo(status);return response;
    }
    private JsonNode json(MockHttpServletRequestBuilder r,String token,Object body,int status)throws Exception {
        return mapper.readTree(call(r,token,body,status).getContentAsByteArray());
    }
    private String user(boolean admin)throws Exception {
        var s=json(post("/api/v1/auth/register"),null,Map.of("login","pv_"+UUID.randomUUID().toString().replace("-",""),"password","abcdef"),201);
        if(admin)db.jdbc.update("update user_accounts set role='ADMIN' where id=?",s.at("/user/id").asText());
        return s.path("accessToken").asText();
    }
    private JsonNode version(String admin)throws Exception {
        var v=json(post("/api/v1/benchmarks"),admin,Map.of("spec",Map.of("title","Synthetic preview compatibility "+UUID.randomUUID(),"category","FRONTEND","prompt","Synthetic isolated preview fixture.","output",Map.of("kind","STATIC_SITE"))),201);
        String id=v.path("id").asText();call(post("/api/v1/versions/"+id+"/request-review"),admin,null,200);
        return json(post("/api/v1/admin/versions/"+id+"/review"),admin,Map.of("approve",true),200);
    }
    private byte[] zip(Map<String,String> files)throws Exception {
        var bytes=new ByteArrayOutputStream();try(var zip=new ZipOutputStream(bytes)) {
            for(var e:files.entrySet()){zip.putNextEntry(new ZipEntry(e.getKey()));zip.write(e.getValue().getBytes(StandardCharsets.UTF_8));zip.closeEntry();}
        }return bytes.toByteArray();
    }
    private JsonNode submission(String owner,JsonNode version,byte[] bytes)throws Exception {
        var asset=json(multipart("/api/v1/assets").file(new MockMultipartFile("file","fixture.zip","application/zip",bytes)).param("purpose","SUBMISSION"),owner,null,201);
        var draft=json(post("/api/v1/versions/"+version.path("id").asText()+"/submissions").header("Idempotency-Key","preview-"+UUID.randomUUID()),owner,
            Map.of("manifestHash",version.path("manifestHash").asText(),"assetId",asset.path("id").asText(),"run",Map.of("model","Synthetic preview model "+UUID.randomUUID())),201);
        return json(post("/api/v1/submissions/"+draft.path("id").asText()+"/seal"),owner,null,200);
    }
    private org.springframework.mock.web.MockHttpServletResponse preview(String path,int status)throws Exception {
        return call(get("/internal/preview"+path).header("X-Preview-Key",SECRET),null,null,status);
    }
    @Test void rootBuildAssetsStayWithinBothPublicAndAnonymousNamespacesWithoutChangingOriginals()throws Exception {
        String admin=user(true),owner=user(false),voter=user(false);var v=version(admin);
        String html="<!doctype html><script type='module' src='/assets/main.js?v=1#entry'></script><link rel=stylesheet href=\"/assets/main.css\">";
        byte[] original=zip(Map.of("project/dist/index.html",html,"project/dist/assets/main.js","import('/assets/chunk.js');","project/dist/assets/chunk.js","export default 7;","project/dist/assets/main.css","body{background:url(/images/paper.png)}","project/dist/images/paper.png","synthetic bytes"));
        var a=submission(owner,v,original);submission(owner,v,zip(Map.of("index.html","<!doctype html><body>Other synthetic work</body>")));
        String sid=a.path("id").asText();String publicPrefix="/submissions/"+sid+"/site/";
        assertThat(preview(publicPrefix+"index.html",302).getHeader("Location")).isEqualTo(publicPrefix+"project/dist/index.html");
        var document=preview(publicPrefix+"project/dist/index.html",200);
        assertThat(document.getContentAsString(StandardCharsets.UTF_8)).contains(publicPrefix+"project/dist/assets/main.js?v=1#entry",publicPrefix+"project/dist/assets/main.css");
        assertThat(preview(publicPrefix+"project/dist/assets/main.js",200).getContentAsString(StandardCharsets.UTF_8)).contains(publicPrefix+"project/dist/assets/chunk.js");
        assertThat(preview(publicPrefix+"project/dist/assets/main.css",200).getContentAsString(StandardCharsets.UTF_8)).contains("url("+publicPrefix+"project/dist/images/paper.png)");
        var round=json(post("/api/v1/versions/"+v.path("id").asText()+"/comparison-rounds"),voter,Map.of("mode","ANONYMOUS"),200);
        String pid=round.at("/pair/id").asText();String side=db.jdbc.queryForObject("select if(left_id=?,'left','right') from blind_pairs where id=?",String.class,sid,pid);
        String anonymous="/pairs/"+pid+"/"+side+"/";
        assertThat(preview(anonymous+"index.html",302).getHeader("Location")).isEqualTo(anonymous+"project/dist/index.html");
        var blind=preview(anonymous+"project/dist/index.html",200);
        assertThat(blind.getContentAsString(StandardCharsets.UTF_8)).contains(anonymous+"project/dist/assets/main.js").doesNotContain(sid,owner,"/submissions/");
        assertThat(blind.getHeader("Content-Security-Policy")).contains("sandbox allow-scripts","base-uri 'none'","form-action 'none'",anonymous).doesNotContain("allow-same-origin");
        assertThat(blind.getHeader("X-OBH-Preview-Policy")).isEqualTo("static-v3");
        assertThat(call(get("/api/v1/assets/"+a.at("/asset/id").asText()+"/download"),null,null,200).getContentAsByteArray()).isEqualTo(original);
    }
    @Test void externalMissingPrivateAndTraversalReferencesAreNeverRebasedOrExposed()throws Exception {
        String admin=user(true),owner=user(false);var v=version(admin);
        String html="<!doctype html><script src='https://cdn.jsdelivr.net/lib.js'></script><script src='//unpkg.com/lib.js'></script><img src='/missing.png'><script>const a='/../private.js',b='/%2e%2e/private.js',c='/node_modules/tool.js',d='/.env.json',e='/api/v1/auth/session';</script>";
        var a=submission(owner,v,zip(Map.of("index.html",html,"node_modules/tool.js","private module",".env.json","private fixture","private.js","must not traverse")));
        String prefix="/submissions/"+a.path("id").asText()+"/site/";
        assertThat(preview(prefix+"index.html",200).getContentAsString(StandardCharsets.UTF_8)).isEqualTo(html);
        preview(prefix+"node_modules/tool.js",404);preview(prefix+".env.json",404);
        call(get("/internal/preview"+prefix+"index.html").header("X-Preview-Key","incorrect"),null,null,404);
    }
    @Test void percentEncodedPathsQueriesFragmentsAndAssetRootFallbackRetainMeaning()throws Exception {
        String admin=user(true),owner=user(false);var v=version(admin);
        var a=submission(owner,v,zip(Map.of("dist/index.html","<!doctype html><img src='/pictures/My%20Image.svg?v=1&amp;a=2#symbol'><img src='/pictures/O%27Reilly%26Sons.svg'><script src='/assets/main.js'></script>",
            "pictures/My Image.svg","<svg/>","pictures/O'Reilly&Sons.svg","<svg/>","dist/assets/main.js","const literal='https://example.org/assets/main.js';")));
        String prefix="/submissions/"+a.path("id").asText()+"/site/";
        assertThat(preview(prefix+"dist/index.html",200).getContentAsString(StandardCharsets.UTF_8)).contains(prefix+"pictures/My%20Image.svg?v=1&amp;a=2#symbol",prefix+"pictures/O%27Reilly%26Sons.svg",prefix+"dist/assets/main.js");
        assertThat(preview(prefix+"dist/assets/main.js",200).getContentAsString(StandardCharsets.UTF_8)).isEqualTo("const literal='https://example.org/assets/main.js';");
    }
    @Test void expiredPairAndHiddenSubmissionKeepExistingAccessRules()throws Exception {
        String admin=user(true),owner=user(false),voter=user(false);var v=version(admin);
        var a=submission(owner,v,zip(Map.of("index.html","<!doctype html><script src='/assets/main.js'></script>","assets/main.js","console.log('synthetic');")));
        submission(owner,v,zip(Map.of("index.html","<!doctype html><body>Other synthetic work</body>")));
        var r=json(post("/api/v1/versions/"+v.path("id").asText()+"/comparison-rounds"),voter,Map.of("mode","ANONYMOUS"),200);
        String pid=r.at("/pair/id").asText();db.jdbc.update("update blind_pairs set expires_at=date_sub(utc_timestamp(6),interval 1 second) where id=?",pid);
        preview("/pairs/"+pid+"/left/index.html",410);
        call(post("/api/v1/admin/submissions/"+a.path("id").asText()+"/hide"),admin,Map.of("note","Synthetic preview visibility check"),204);
        preview("/submissions/"+a.path("id").asText()+"/site/index.html",404);
    }
    @Test void rootFallbackDoesNotFailWhenTheFirstNestedCandidateExceedsTheArchivePathLimit()throws Exception {
        String admin=user(true),owner=user(false);var v=version(admin);
        String root="project/"+"a".repeat(80)+"/dist/";
        String image="images/"+"b".repeat(90)+".svg";
        var a=submission(owner,v,zip(Map.of(root+"index.html","<!doctype html><img src='/"+image+"'>",image,"<svg/>")));
        String prefix="/submissions/"+a.path("id").asText()+"/site/";
        assertThat(preview(prefix+root+"index.html",200).getContentAsString(StandardCharsets.UTF_8)).contains(prefix+image);
    }
}
