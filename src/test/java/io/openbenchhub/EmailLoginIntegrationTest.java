package io.openbenchhub;

import com.fasterxml.jackson.databind.*;
import io.openbenchhub.auth.*;
import io.openbenchhub.common.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.*;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

@SpringBootTest(properties={"app.mail.enabled=true","app.mail.host=127.0.0.1","app.mail.from=test@openbenchhub.invalid","app.mail.starttls=false","app.mail.initial-delay-ms=3600000","app.mail.outbox-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=","app.mail.login-enabled=true","app.mail.login-code-key=AQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQE="})
@AutoConfigureMockMvc @ActiveProfiles("test")
class EmailLoginIntegrationTest {
    static final ServerSocket smtp;static final BlockingQueue<String> messages=new LinkedBlockingQueue<>();
    static {try{smtp=new ServerSocket(0,5,InetAddress.getLoopbackAddress());Thread.ofPlatform().daemon(true).start(()->{while(!smtp.isClosed())try(var socket=smtp.accept();var reader=new BufferedReader(new InputStreamReader(socket.getInputStream(),StandardCharsets.UTF_8));var out=new PrintWriter(socket.getOutputStream(),true,StandardCharsets.UTF_8)){out.print("220 isolated test smtp\r\n");out.flush();boolean data=false;var body=new StringBuilder();String line;while((line=reader.readLine())!=null){if(data){if(line.equals(".")){messages.add(body.toString());data=false;out.print("250 accepted\r\n");}else body.append(line).append("\r\n");}else if(line.startsWith("DATA")){data=true;out.print("354 continue\r\n");}else if(line.startsWith("QUIT")){out.print("221 bye\r\n");out.flush();break;}else out.print("250 ok\r\n");out.flush();}}catch(IOException ignored){}});}catch(IOException ex){throw new ExceptionInInitializerError(ex);}}
    @DynamicPropertySource static void properties(DynamicPropertyRegistry r){r.add("app.mail.port",smtp::getLocalPort);}
    @Autowired MockMvc mvc;@Autowired ObjectMapper mapper;@Autowired Db db;@Autowired Json json;@Autowired AuthService auth;@Autowired RecoveryMail mail;@Autowired EmailLoginService codes;@Autowired PlatformTransactionManager transactions;
    record Fixture(String id,String email){}
    Fixture fixture(){var session=auth.register("code_"+UUID.randomUUID().toString().replace("-",""),"abcdef");String email=UUID.randomUUID()+"@example.invalid";db.jdbc.update("update user_accounts set email=? where id=?",email,session.user().id());return new Fixture(session.user().id(),email);}
    org.springframework.mock.web.MockHttpServletResponse call(MockHttpServletRequestBuilder request,Object body)throws Exception{return mvc.perform(request.with(r->{r.setRemoteAddr("email-code-test-"+UUID.randomUUID());return r;}).header("Origin","http://localhost:5173").header("X-OBH-Browser","1").contentType("application/json").content(mapper.writeValueAsBytes(body))).andReturn().getResponse();}
    void request(Fixture f)throws Exception{var r=call(post("/api/v1/auth/browser/email-code/request"),Map.of("email",f.email()));assertThat(r.getStatus()).as(r.getContentAsString()).isEqualTo(200);}
    String deliveredCode()throws Exception{mail.deliver();String raw=messages.poll(5,TimeUnit.SECONDS);assertThat(raw).isNotNull();var message=new jakarta.mail.internet.MimeMessage(jakarta.mail.Session.getInstance(new Properties()),new ByteArrayInputStream(raw.getBytes(StandardCharsets.UTF_8)));var match=java.util.regex.Pattern.compile("验证码是：([0-9]{6})").matcher(MailTestContent.plain(message));assertThat(match.find()).isTrue();return match.group(1);}
    int login(Fixture f,String code)throws Exception{return call(post("/api/v1/auth/browser/email-code/login"),Map.of("email",f.email(),"code",code)).getStatus();}
    @Test void verifiedMailboxIssuesOnlyHttpOnlySessionAndCodeIsSingleUse()throws Exception{
        var f=fixture();request(f);String code=deliveredCode();var row=db.one("select * from email_login_codes where user_id=?",f.id());assertThat(row.get("code_hash")).isNotEqualTo(code);assertThat(db.jdbc.queryForObject("select payload from mail_outbox order by created_at desc limit 1",String.class)).doesNotContain(code,f.email());
        var response=call(post("/api/v1/auth/browser/email-code/login"),Map.of("email",f.email().toUpperCase(Locale.ROOT),"code",code));assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(200);assertThat(response.getHeader("Set-Cookie")).contains("HttpOnly","SameSite=Lax","obh_session=obh_web_");assertThat(response.getContentAsString()).doesNotContain("accessToken","obh_web_");assertThat(mapper.readTree(response.getContentAsString()).path("user").path("id").asText()).isEqualTo(f.id());assertThat(login(f,code)).isEqualTo(401);
    }
    @Test void failedAttemptsCommitAndCorrectCodeIsLockedOutAfterFiveFailures()throws Exception{
        var f=fixture();request(f);String code=deliveredCode(),wrong=code.equals("000000")?"000001":"000000";
        for(int n=0;n<5;n++)assertThat(login(f,wrong)).isEqualTo(401);
        assertThat(db.jdbc.queryForObject("select attempts from email_login_codes where user_id=?",Integer.class,f.id())).isEqualTo(5);assertThat(login(f,code)).isEqualTo(401);
    }
    @Test void cooldownResendAndExpiredCodesAreEnforced()throws Exception{
        var f=fixture();request(f);String first=deliveredCode();String nonce=db.jdbc.queryForObject("select nonce from email_login_codes where user_id=?",String.class,f.id());request(f);assertThat(db.jdbc.queryForObject("select nonce from email_login_codes where user_id=?",String.class,f.id())).isEqualTo(nonce);
        db.jdbc.update("update email_login_codes set next_send_at=utc_timestamp()-interval 1 second where user_id=?",f.id());request(f);String latest=deliveredCode();assertThat(db.jdbc.queryForObject("select nonce from email_login_codes where user_id=?",String.class,f.id())).isNotEqualTo(nonce);
        assertThat(latest).isNotEqualTo(first);assertThat(login(f,first)).isEqualTo(401);
        db.jdbc.update("update email_login_codes set expires_at=utc_timestamp()-interval 1 second where user_id=?",f.id());assertThat(login(f,latest)).isEqualTo(401);
    }
    @Test void passwordMailboxAndAccountStatusChangesInvalidateIssuedCodes()throws Exception{
        for(String change:List.of("password","email","disabled")){
            var f=fixture();request(f);String code=deliveredCode();
            if(change.equals("password"))db.jdbc.update("update user_accounts set password_hash=concat(password_hash,'x') where id=?",f.id());
            else if(change.equals("email"))db.jdbc.update("update user_accounts set email=null where id=?",f.id());
            else db.jdbc.update("update user_accounts set disabled=true where id=?",f.id());
            assertThat(login(f,code)).as(change).isEqualTo(401);
        }
    }
    @Test void unknownAndDisabledMailboxesGetSameResponseAndNoMail()throws Exception{
        var disabled=fixture();db.jdbc.update("update user_accounts set disabled=true where id=?",disabled.id());var unknown=new Fixture("",UUID.randomUUID()+"@example.invalid");long before=db.jdbc.queryForObject("select count(*) from mail_outbox",Long.class);
        var a=call(post("/api/v1/auth/browser/email-code/request"),Map.of("email",unknown.email()));var b=call(post("/api/v1/auth/browser/email-code/request"),Map.of("email",disabled.email()));assertThat(a.getStatus()).isEqualTo(200);assertThat(b.getStatus()).isEqualTo(200);assertThat(a.getContentAsString()).isEqualTo(b.getContentAsString());assertThat(db.jdbc.queryForObject("select count(*) from mail_outbox",Long.class)).isEqualTo(before);
        assertThat(login(unknown,"123456")).isEqualTo(401);assertThat(login(disabled,"123456")).isEqualTo(401);
    }
    @Test void concurrentUseOfOneCodeCreatesExactlyOneSession()throws Exception{
        var f=fixture();request(f);String code=deliveredCode();long before=db.jdbc.queryForObject("select count(*) from auth_tokens where user_id=?",Long.class,f.id());var start=new CountDownLatch(1);
        try(var pool=Executors.newFixedThreadPool(2)){var tasks=new ArrayList<Future<Integer>>();for(int n=0;n<2;n++)tasks.add(pool.submit(()->{start.await();return login(f,code);}));start.countDown();assertThat(List.of(tasks.get(0).get(15,TimeUnit.SECONDS),tasks.get(1).get(15,TimeUnit.SECONDS))).containsExactlyInAnyOrder(200,401);}
        assertThat(db.jdbc.queryForObject("select count(*) from auth_tokens where user_id=?",Long.class,f.id())).isEqualTo(before+1);
    }
    @Test void concurrentEnqueueCannotOvershootDailyBudget()throws Exception{
        int limit=db.jdbc.queryForObject("select queued from mail_send_guard where id=1",Integer.class)+1;
        var bounded=new RecoveryMail(db,json,true,"127.0.0.1",smtp.getLocalPort(),"","","test@example.invalid",false,false,"AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",limit,"http://localhost:5173");var ids=new ConcurrentLinkedQueue<String>();var start=new CountDownLatch(1);var snapshots=new CountDownLatch(2);
        try(var pool=Executors.newFixedThreadPool(2)){
            List<Future<Integer>> results=new ArrayList<>();for(int n=0;n<2;n++)results.add(pool.submit(()->{start.await();try{return new TransactionTemplate(transactions).execute(tx->{db.jdbc.queryForObject("select count(*) from mail_outbox",Long.class);snapshots.countDown();try{if(!snapshots.await(5,TimeUnit.SECONDS))throw new IllegalStateException("Snapshot setup timed out");}catch(InterruptedException ex){Thread.currentThread().interrupt();throw new IllegalStateException(ex);}ids.add(bounded.enqueue("budget@example.invalid","Isolated budget check","test",Instant.now().plusSeconds(60)));return 200;});}catch(ApiException ex){return ex.status.value();}}));start.countDown();assertThat(List.of(results.get(0).get(15,TimeUnit.SECONDS),results.get(1).get(15,TimeUnit.SECONDS))).containsExactlyInAnyOrder(200,429);
        }finally{for(String id:ids)db.jdbc.update("update mail_outbox set status='EXPIRED',payload='' where id=?",id);}
    }
    @Test void workerDrainsABoundedBatchAndSkipsExpiredMessages()throws Exception{
        List<String> ids=new ArrayList<>();try{
            ids.add(mail.enqueue("expired@example.invalid","expired","test",Instant.now().minusSeconds(1)));
            for(int n=0;n<3;n++)ids.add(mail.enqueue("batch@example.invalid","batch","test",Instant.now().plusSeconds(60)));
            mail.deliver();assertThat(messages.size()).isEqualTo(3);messages.clear();
            assertThat(db.jdbc.queryForObject("select status from mail_outbox where id=?",String.class,ids.getFirst())).isEqualTo("EXPIRED");
            for(String id:ids.subList(1,ids.size()))assertThat(db.jdbc.queryForObject("select status from mail_outbox where id=?",String.class,id)).isEqualTo("SENT");
        }finally{for(String id:ids)db.jdbc.update("update mail_outbox set status='EXPIRED',payload='' where id=?",id);}
    }
}
