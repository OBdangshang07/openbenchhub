package io.openbenchhub;

import com.fasterxml.jackson.databind.*;
import io.openbenchhub.auth.*;
import io.openbenchhub.common.Db;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.*;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

@SpringBootTest(properties={"app.mail.enabled=true","app.mail.host=127.0.0.1","app.mail.from=test@openbenchhub.invalid","app.mail.starttls=false","app.mail.initial-delay-ms=3600000","app.mail.outbox-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="})
@AutoConfigureMockMvc @ActiveProfiles("test")
class RecoveryIntegrationTest {
    static final ServerSocket smtp;static final BlockingQueue<String> messages=new LinkedBlockingQueue<>();
    static {try{smtp=new ServerSocket(0,5,InetAddress.getLoopbackAddress());Thread.ofPlatform().daemon(true).start(()->{while(!smtp.isClosed())try(var socket=smtp.accept();var reader=new BufferedReader(new InputStreamReader(socket.getInputStream(),StandardCharsets.UTF_8));var out=new PrintWriter(socket.getOutputStream(),true,StandardCharsets.UTF_8)){out.print("220 local test smtp\r\n");out.flush();boolean data=false;var body=new StringBuilder();String line;while((line=reader.readLine())!=null){if(data){if(line.equals(".")){messages.add(body.toString());data=false;out.print("250 accepted\r\n");}else body.append(line).append("\r\n");}else if(line.startsWith("DATA")){data=true;out.print("354 continue\r\n");}else if(line.startsWith("QUIT")){out.print("221 bye\r\n");out.flush();break;}else out.print("250 ok\r\n");out.flush();}}catch(IOException ignored){}});}catch(IOException ex){throw new ExceptionInInitializerError(ex);}}
    @DynamicPropertySource static void properties(DynamicPropertyRegistry r){r.add("app.mail.port",smtp::getLocalPort);}
    @Autowired MockMvc mvc;@Autowired ObjectMapper mapper;@Autowired Db db;@Autowired AuthService auth;@Autowired RecoveryMail mail;
    private JsonNode call(MockHttpServletRequestBuilder req,String bearer,Object body,int status)throws Exception{req.with(r->{r.setRemoteAddr("email-test-"+UUID.randomUUID());return r;});if(bearer!=null)req.header("Authorization","Bearer "+bearer);if(body!=null)req.contentType("application/json").content(mapper.writeValueAsBytes(body));var res=mvc.perform(req).andReturn().getResponse();assertThat(res.getStatus()).as(res.getContentAsString()).isEqualTo(status);String value=res.getContentAsString();return value.isBlank()?mapper.createObjectNode():mapper.readTree(value);}
    private String nextToken()throws Exception{mail.deliver();String raw=messages.poll(5,TimeUnit.SECONDS);assertThat(raw).isNotNull();var msg=new jakarta.mail.internet.MimeMessage(jakarta.mail.Session.getInstance(new Properties()),new ByteArrayInputStream(raw.getBytes(StandardCharsets.UTF_8)));var match=java.util.regex.Pattern.compile("#token=([A-Za-z0-9_-]+)").matcher(MailTestContent.plain(msg));assertThat(match.find()).isTrue();return match.group(1);}
    @Test void realLocalSmtpBindingResetSingleUseAndRevocation()throws Exception{
        var u=auth.register("mail_"+UUID.randomUUID().toString().replace("-",""),"abcdef");var browser=auth.browserLogin(u.user().login(),"abcdef");String email=UUID.randomUUID()+"@example.invalid";
        call(post("/api/v1/auth/email/bind"),u.accessToken(),Map.of("email",email,"currentPassword","abcdef"),200);
        String queued=db.jdbc.queryForObject("select payload from mail_outbox where status='PENDING' order by created_at desc limit 1",String.class);assertThat(queued).doesNotContain(email,"token=","abcdef");
        String binding=nextToken();call(post("/api/v1/auth/email/confirm"),u.accessToken(),Map.of("token",binding),200);call(post("/api/v1/auth/email/confirm"),u.accessToken(),Map.of("token",binding),400);
        assertThat(call(get("/api/v1/auth/email"),u.accessToken(),null,200).path("email").asText()).isEqualTo(email);
        var unknown=call(post("/api/v1/auth/recovery/request"),null,Map.of("login","missing_"+UUID.randomUUID()),200);
        assertThat(call(post("/api/v1/auth/recovery/request"),null,Map.of("login",u.user().login()),200)).isEqualTo(unknown);
        String reset=nextToken();call(post("/api/v1/auth/recovery/reset"),null,Map.of("token",reset,"newPassword","new123"),200);
        assertThat(auth.authenticate(u.accessToken())).isNull();assertThat(auth.authenticate(browser.accessToken())).isNull();assertThat(auth.login(u.user().login(),"new123").user().id()).isEqualTo(u.user().id());
        call(post("/api/v1/auth/recovery/reset"),null,Map.of("token",reset,"newPassword","xyz123"),400);
    }
    @Test void expiredAndCrossAccountLinksCannotBindAndPasswordChangeInvalidatesLink()throws Exception{
        var u=auth.register("email_"+UUID.randomUUID().toString().replace("-",""),"abcdef");var other=auth.register("email_"+UUID.randomUUID().toString().replace("-",""),"abcdef");
        call(post("/api/v1/auth/email/bind"),u.accessToken(),Map.of("email",UUID.randomUUID()+"@example.invalid","currentPassword","abcdef"),200);String token=nextToken();
        call(post("/api/v1/auth/email/confirm"),other.accessToken(),Map.of("token",token),400);
        call(post("/api/v1/auth/change-password"),u.accessToken(),Map.of("currentPassword","abcdef","newPassword","changed"),200);
        call(post("/api/v1/auth/email/confirm"),auth.login(u.user().login(),"changed").accessToken(),Map.of("token",token),400);
        db.jdbc.update("update email_tokens set expires_at=date_sub(utc_timestamp(),interval 1 day) where user_id=?",u.user().id());
        call(post("/api/v1/auth/email/confirm"),auth.login(u.user().login(),"changed").accessToken(),Map.of("token",token),400);
    }
}
