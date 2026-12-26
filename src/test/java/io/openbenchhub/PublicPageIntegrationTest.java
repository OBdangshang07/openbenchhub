package io.openbenchhub;

import com.fasterxml.jackson.databind.*;
import com.sun.net.httpserver.HttpServer;
import io.openbenchhub.auth.*;
import io.openbenchhub.common.Db;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.*;
import org.springframework.test.web.servlet.MockMvc;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

@SpringBootTest @AutoConfigureMockMvc @ActiveProfiles("test")
class PublicPageIntegrationTest {
    static final HttpServer shell;
    static {try{shell=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);shell.createContext("/",exchange->{byte[] html="<!doctype html><html><head><title>Generic shell</title><script type=\"module\" src=\"/assets/exact-build.js\"></script></head><body><div id=\"app\"></div></body></html>".getBytes(StandardCharsets.UTF_8);exchange.sendResponseHeaders(200,html.length);exchange.getResponseBody().write(html);exchange.close();});shell.setExecutor(java.util.concurrent.Executors.newCachedThreadPool(Thread.ofPlatform().daemon(true).factory()));shell.start();}catch(Exception ex){throw new ExceptionInInitializerError(ex);}}
    @DynamicPropertySource static void config(DynamicPropertyRegistry r){r.add("app.spa-shell-url",()->"http://127.0.0.1:"+shell.getAddress().getPort()+"/index.html");}
    @Autowired MockMvc mvc;@Autowired AuthService auth;@Autowired Db db;@Autowired ObjectMapper mapper;@Autowired RequestLimits limits;
    @Test void publishedMetadataIsEscapedAndUsesExactSpaShellWhileDraftsStayPrivate()throws Exception{
        var u=auth.register("seo_"+UUID.randomUUID().toString().replace("-",""),"abcdef");db.jdbc.update("update user_accounts set role='ADMIN' where id=?",u.user().id());
        String malicious="公开测试 </title><script>alert(1)</script>";
        var created=mvc.perform(post("/api/v1/benchmarks").header("Authorization","Bearer "+u.accessToken()).contentType("application/json").content(mapper.writeValueAsBytes(Map.of("spec",Map.of("title",malicious,"category","WRITING","prompt","Test"))))).andReturn().getResponse();assertThat(created.getStatus()).isEqualTo(201);var v=mapper.readTree(created.getContentAsString(StandardCharsets.UTF_8));String id=v.path("id").asText(),slug=v.path("slug").asText();
        var hidden=mvc.perform(get("/public-page/b/"+slug).header("Authorization","Bearer "+u.accessToken())).andReturn().getResponse();assertThat(hidden.getStatus()).isEqualTo(404);assertThat(hidden.getContentAsString()).doesNotContain(malicious).contains("noindex");
        assertThat(mvc.perform(get("/sitemap.xml")).andReturn().getResponse().getContentAsString()).doesNotContain(slug);
        assertThat(mvc.perform(post("/api/v1/versions/"+id+"/request-review").header("Authorization","Bearer "+u.accessToken())).andReturn().getResponse().getStatus()).isEqualTo(200);
        assertThat(mvc.perform(post("/api/v1/admin/versions/"+id+"/review").header("Authorization","Bearer "+u.accessToken()).contentType("application/json").content("{\"approve\":true}")).andReturn().getResponse().getStatus()).isEqualTo(200);
        var page=mvc.perform(get("/public-page/b/"+slug).header("Host","evil.example")).andReturn().getResponse();String html=page.getContentAsString(StandardCharsets.UTF_8);assertThat(page.getStatus()).isEqualTo(200);assertThat(html).contains("og:title","&lt;script&gt;","/assets/exact-build.js","http://localhost:5173/b/"+slug).doesNotContain("<script>alert(1)","evil.example","Generic shell");
        assertThat(mvc.perform(get("/sitemap.xml")).andReturn().getResponse().getContentAsString()).contains(slug);
        assertThat(mvc.perform(get("/robots.txt")).andReturn().getResponse().getContentAsString()).contains("Disallow: /admin","Sitemap:");
        for(String path:List.of("/public-page/b/"+slug,"/sitemap.xml","/robots.txt"))
            assertThat(mvc.perform(head(path)).andReturn().getResponse().getStatus()).isEqualTo(200);
    }
    @Test void productionBrowserCookieIsHostOnlySecureAndHttpOnly()throws Exception{
        var u=auth.register("secure_"+UUID.randomUUID().toString().replace("-",""),"abcdef");
        var controller=new BrowserAuthController(auth,limits,"https://openbenchhub.com");var req=new org.springframework.mock.web.MockHttpServletRequest();req.setRemoteAddr("secure-cookie-fixture");
        var response=controller.login(new AuthController.Credentials(u.user().login(),"abcdef"),req);
        assertThat(response.getHeaders().getFirst("Set-Cookie")).contains("__Host-obh_session=","Secure","HttpOnly","SameSite=Lax","Path=/").doesNotContain("Domain=");
    }
}
