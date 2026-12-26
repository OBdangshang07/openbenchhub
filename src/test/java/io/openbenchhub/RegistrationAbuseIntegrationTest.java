package io.openbenchhub;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.openbenchhub.auth.RegistrationPolicy;
import io.openbenchhub.common.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

@SpringBootTest(properties="app.registration.ip-per-day=2") @AutoConfigureMockMvc @ActiveProfiles("test")
class RegistrationAbuseIntegrationTest {
    @Autowired MockMvc mvc; @Autowired ObjectMapper mapper; @Autowired Db db;
    @Autowired PlatformTransactionManager transactions;
    private org.springframework.mock.web.MockHttpServletResponse register(String ip,String login,boolean browser)throws Exception {
        return mvc.perform(post(browser?"/api/v1/auth/browser/register":"/api/v1/auth/register")
            .header("X-Forwarded-For",UUID.randomUUID().toString()).header("Origin","http://localhost:5173").header("X-OBH-Browser","1")
            .with(r->{r.setRemoteAddr(ip);return r;}).contentType("application/json")
            .content(mapper.writeValueAsBytes(Map.of("login",login,"password","abcdef","displayName","隔离注册测试"))))
            .andReturn().getResponse();
    }
    private String login(){return "admission_"+UUID.randomUUID().toString().replace("-","");}
    private long sources(String ip){return db.jdbc.queryForObject("select count(*) from registration_sources where source_ip=?",Long.class,ip);}
    @Test void apiAndBrowserShareDailyQuotaAndIgnoreSpoofedForwardingHeaders()throws Exception {
        String ip="reg-source-"+UUID.randomUUID();
        var api=register(ip,login(),false);assertThat(api.getStatus()).as(api.getContentAsString()).isEqualTo(201);
        var browser=register(ip,login(),true);assertThat(browser.getStatus()).as(browser.getContentAsString()).isEqualTo(200);
        assertThat(api.getContentAsString()).doesNotContain("sourceIp","source_ip",ip);
        assertThat(browser.getContentAsString()).doesNotContain("sourceIp","source_ip",ip);
        var rejected=register(ip,login(),false);assertThat(rejected.getStatus()).isEqualTo(429);
        assertThat(rejected.getHeader("Retry-After")).isEqualTo("86400");assertThat(sources(ip)).isEqualTo(2);
        assertThat(register("different-"+UUID.randomUUID(),login(),false).getStatus()).isEqualTo(201);
    }
    @Test void concurrentAdmissionsCannotExceedSuccessfulRegistrationQuota()throws Exception {
        String ip="concurrent-"+UUID.randomUUID();var start=new CountDownLatch(1);
        try(var pool=Executors.newFixedThreadPool(6)) {
            var jobs=new ArrayList<Future<Integer>>();
            for(int i=0;i<6;i++){boolean browser=i%2==0;jobs.add(pool.submit(()->{start.await();return register(ip,login(),browser).getStatus();}));}
            start.countDown();int successes=0;
            for(var job:jobs){int status=job.get(30,TimeUnit.SECONDS);assertThat(status).isIn(200,201,429);if(status!=429)successes++;}
            assertThat(successes).isEqualTo(2);assertThat(sources(ip)).isEqualTo(2);
        }
    }
    @Test void failedRegistrationDoesNotConsumeDailySuccessQuota()throws Exception {
        String ip="failed-"+UUID.randomUUID(),login=login();
        assertThat(register(ip,login,false).getStatus()).isEqualTo(201);
        assertThat(register(ip,login,false).getStatus()).isEqualTo(409);
        assertThat(sources(ip)).isEqualTo(1);
        assertThat(register(ip,login(),true).getStatus()).isEqualTo(200);
        assertThat(sources(ip)).isEqualTo(2);
    }
    @Test void globalQuotaAndPauseFailBeforeWritingAnySource() {
        int count=db.jdbc.queryForObject("select count(*) from user_accounts where created_at>UTC_TIMESTAMP(6)-interval 1 hour",Integer.class);
        if(count==0)db.jdbc.update("insert into user_accounts(id,created_at,login,password_hash,role,disabled,display_name) values (?,?,?,'unused-fixture','USER',false,'Isolated admission fixture')",Db.id(),Db.now(),login());
        count=Math.max(1,count);var quota=new RegistrationPolicy(db,true,count,5);
        var transaction=new TransactionTemplate(transactions);
        assertThatThrownBy(()->transaction.execute(s->{quota.admit("quota-fixture");return null;}))
            .isInstanceOfSatisfying(ApiException.class,e->assertThat(e.status.value()).isEqualTo(429));
        var paused=new RegistrationPolicy(db,false,100000,5);
        assertThatThrownBy(()->transaction.execute(s->{paused.admit("pause-fixture");return null;}))
            .isInstanceOfSatisfying(ApiException.class,e->assertThat(e.code).isEqualTo("REGISTRATION_PAUSED"));
        assertThat(sources("quota-fixture")).isZero();assertThat(sources("pause-fixture")).isZero();
    }
}
