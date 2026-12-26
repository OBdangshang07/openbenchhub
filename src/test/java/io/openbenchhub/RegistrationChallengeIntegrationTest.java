package io.openbenchhub;

import com.sun.net.httpserver.HttpServer;
import io.openbenchhub.common.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.*;
import org.springframework.test.web.servlet.MockMvc;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

@SpringBootTest(properties={"app.security.turnstile.enabled=true","app.security.turnstile.site-key=isolated-public-key","app.security.turnstile.secret-key=isolated-private-secret"})
@AutoConfigureMockMvc @ActiveProfiles("test")
class RegistrationChallengeIntegrationTest {
    static final HttpServer verifier;
    static {try{verifier=HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(),0),0);verifier.createContext("/verify",exchange->{
        String body=new String(exchange.getRequestBody().readAllBytes(),StandardCharsets.UTF_8);
        boolean wrongHost=body.contains("wronghost"),wrongAction=body.contains("wrongaction"),expired=body.contains("expired"),unavailable=body.contains("unavailable");
        String response="{\"success\":true,\"hostname\":\""+(wrongHost?"attacker.invalid":"localhost")+"\",\"action\":\""+(wrongAction?"login":"register")+"\",\"challenge_ts\":\""+Instant.now().minusSeconds(expired?600:0)+"\"}";
        byte[] bytes=response.getBytes(StandardCharsets.UTF_8);exchange.sendResponseHeaders(unavailable?503:200,bytes.length);try(var out=exchange.getResponseBody()){out.write(bytes);}
    });verifier.setExecutor(java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor());verifier.start();}catch(Exception e){throw new ExceptionInInitializerError(e);}}
    @DynamicPropertySource static void properties(DynamicPropertyRegistry r){r.add("app.security.turnstile.verify-url",()->"http://127.0.0.1:"+verifier.getAddress().getPort()+"/verify");}
    @org.junit.jupiter.api.AfterAll static void stopVerifier(){verifier.stop(0);}
    @Autowired MockMvc mvc;@Autowired Json json;@Autowired Db db;
    private org.springframework.mock.web.MockHttpServletResponse register(String token,boolean browser)throws Exception {
        var input=new HashMap<String,Object>();input.put("login","ch_"+UUID.randomUUID().toString().replace("-",""));input.put("password","abcdef");if(token!=null)input.put("challengeToken",token);
        return mvc.perform(post(browser?"/api/v1/auth/browser/register":"/api/v1/auth/register").with(req->{req.setRemoteAddr("challenge-"+UUID.randomUUID());return req;}).header("Origin","http://localhost:5173").header("X-OBH-Browser","1").contentType("application/json").content(json.write(input))).andReturn().getResponse();
    }
    @Test void bothRegistrationPathsRequireValidPurposeHostnameFreshnessAndSingleUse()throws Exception {
        long before=db.jdbc.queryForObject("select count(*) from user_accounts",Long.class);
        for(String token:Arrays.asList(null,"wronghost-"+UUID.randomUUID(),"wrongaction-"+UUID.randomUUID(),"expired-"+UUID.randomUUID(),"unavailable-"+UUID.randomUUID())){
            var response=register(token,false);assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(400);assertThat(response.getContentAsString()).contains("CHALLENGE_REQUIRED").doesNotContain("isolated-private-secret");
        }
        assertThat(db.jdbc.queryForObject("select count(*) from user_accounts",Long.class)).isEqualTo(before);
        String token="valid-"+UUID.randomUUID();assertThat(register(token,false).getStatus()).isEqualTo(201);assertThat(register(token,true).getStatus()).isEqualTo(400);
        assertThat(register("valid-"+UUID.randomUUID(),true).getStatus()).isEqualTo(200);
        var cap=mvc.perform(get("/api/v1/auth/registration/capabilities")).andReturn().getResponse();assertThat(cap.getStatus()).isEqualTo(200);assertThat(cap.getContentAsString()).contains("isolated-public-key").doesNotContain("isolated-private-secret");
    }
}
