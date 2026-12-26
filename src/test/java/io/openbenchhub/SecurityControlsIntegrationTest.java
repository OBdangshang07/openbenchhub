package io.openbenchhub;

import io.openbenchhub.auth.*;
import io.openbenchhub.common.*;
import io.openbenchhub.storage.UploadAdmission;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.*;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

@SpringBootTest(properties={"app.security.quotas.enabled=true","app.security.admin-step-up-required=true"})
@AutoConfigureMockMvc @ActiveProfiles("test")
class SecurityControlsIntegrationTest {
    @Autowired Db db;@Autowired Json json;@Autowired AuthService auth;@Autowired OperationPolicy policy;
    @Autowired MockMvc mvc;@Autowired PlatformTransactionManager manager;
    private AuthService.Session user(){return auth.register("sec_"+UUID.randomUUID().toString().replace("-",""),"abcdef");}
    private AuthService.Session admin(){var u=user();db.jdbc.update("update user_accounts set role='ADMIN' where id=?",u.user().id());return auth.login(u.user().login(),"abcdef");}
    private org.springframework.mock.web.MockHttpServletResponse call(String path,String token,Object input)throws Exception {
        var request=post(path).header("Authorization","Bearer "+token).contentType("application/json").content(json.write(input));
        return mvc.perform(request).andReturn().getResponse();
    }
    @Test void concurrentWritesRespectBudgetAndRollbackDoesNotSpendIt()throws Exception {
        var u=user();var start=new CountDownLatch(1);var transaction=new TransactionTemplate(manager);
        try(var pool=Executors.newFixedThreadPool(8)) {
            var futures=new ArrayList<Future<Boolean>>();
            for(int i=0;i<8;i++)futures.add(pool.submit(()->{start.await();try{transaction.executeWithoutResult(t->policy.consume(u.user(),OperationPolicy.Operation.BENCHMARK_CREATE,1));return true;}catch(ApiException e){assertThat(e.code).isEqualTo("ACCOUNT_BUDGET_EXCEEDED");return false;}}));
            start.countDown();int successes=0;for(var future:futures)if(future.get(20,TimeUnit.SECONDS))successes++;
            assertThat(successes).isEqualTo(5);
        }
        assertThatThrownBy(()->transaction.executeWithoutResult(t->{policy.consume(u.user(),OperationPolicy.Operation.COMMENT,1);throw new IllegalStateException("fixture rollback");})).isInstanceOf(IllegalStateException.class);
        assertThat(policy.status(u.user()).budgets().stream().filter(x->x.operation().equals("COMMENT")).findFirst().orElseThrow().used()).isZero();
        db.jdbc.update("update security_operation_usage set created_at=UTC_TIMESTAMP(6)-interval 25 hour where user_id=?",u.user().id());
        transaction.executeWithoutResult(t->policy.consume(u.user(),OperationPolicy.Operation.BENCHMARK_CREATE,1));
        db.jdbc.update("update user_accounts set disabled=true where id=?",u.user().id());
        assertThatThrownBy(()->transaction.executeWithoutResult(t->policy.consume(u.user(),OperationPolicy.Operation.COMMENT,1))).isInstanceOf(ApiException.class);
    }
    @Test void stepupIsSessionScopedAndBulkModerationPreservesIndependentVoteExclusion()throws Exception {
        var admin=admin();var target=user();var other=user();
        var input=Map.of("accountIds",List.of(target.user().id()),"action","SUSPEND","note","Isolated security fixture");
        var denied=call("/api/v1/admin/security/actions",admin.accessToken(),input);
        assertThat(denied.getStatus()).isEqualTo(403);assertThat(denied.getContentType()).contains("UTF-8");assertThat(denied.getContentAsString()).contains("为保护管理操作");
        assertThat(db.jdbc.queryForObject("select disabled from user_accounts where id=?",Boolean.class,target.user().id())).isFalse();
        assertThat(call("/api/v1/auth/admin/step-up",other.accessToken(),Map.of("currentPassword","abcdef")).getStatus()).isEqualTo(403);
        assertThat(call("/api/v1/auth/admin/step-up",admin.accessToken(),Map.of("currentPassword","wrong")).getStatus()).isEqualTo(403);
        assertThat(call("/api/v1/auth/admin/step-up",admin.accessToken(),Map.of("currentPassword","abcdef")).getStatus()).isEqualTo(200);
        var second=auth.login(admin.user().login(),"abcdef");
        assertThat(call("/api/v1/admin/security/actions",second.accessToken(),input).getStatus()).isEqualTo(403);
        assertThat(call("/api/v1/admin/security/actions",admin.accessToken(),input).getStatus()).isEqualTo(200);
        assertThat(auth.authenticate(target.accessToken())).isNull();
        assertThat(db.jdbc.queryForObject("select votes_excluded from user_accounts where id=?",Boolean.class,target.user().id())).isTrue();
        assertThat(call("/api/v1/admin/security/actions",admin.accessToken(),Map.of("accountIds",List.of(target.user().id()),"action","ENABLE","note","Restore login only")).getStatus()).isEqualTo(200);
        var row=db.one("select disabled,votes_excluded from user_accounts where id=?",target.user().id());
        assertThat(row.get("disabled")).isEqualTo(false);assertThat(row.get("votes_excluded")).isEqualTo(true);
        assertThat(call("/api/v1/admin/security/actions",admin.accessToken(),Map.of("accountIds",List.of(target.user().id(),admin.user().id()),"action","TRUST","note","Must be atomic")).getStatus()).isEqualTo(400);
        assertThat(db.jdbc.queryForObject("select trust_level from user_accounts where id=?",String.class,target.user().id())).isEqualTo("NEW");
        assertThat(call("/api/v1/admin/security/actions",admin.accessToken(),Map.of("accountIds",List.of(target.user().id()),"action","RESTORE_VOTES","note","Reviewed separately")).getStatus()).isEqualTo(200);
        assertThat(db.jdbc.queryForObject("select votes_excluded from user_accounts where id=?",Boolean.class,target.user().id())).isFalse();
    }
    @Test void trustRequiresExplicitReviewAndAdminListNeverLeaksToNormalUsers()throws Exception {
        var u=user();db.jdbc.update("update user_accounts set created_at=UTC_TIMESTAMP(6)-interval 60 day where id=?",u.user().id());
        assertThat(policy.status(u.user()).trustLevel()).isEqualTo("NEW");
        assertThat(mvc.perform(get("/api/v1/admin/security/accounts").header("Authorization","Bearer "+u.accessToken())).andReturn().getResponse().getStatus()).isEqualTo(403);
        assertThat(mvc.perform(get("/api/v1/me/security-limits").header("Authorization","Bearer "+u.accessToken())).andReturn().getResponse().getContentAsString()).doesNotContain("registrationIp","passwordHash","token_hash");
    }
    @Test void ordinaryUploadUsesStreamsAndNeverMaterializesMultipartBytes()throws Exception {
        var u=user();var file=new MockMultipartFile("file","streamed-fixture.md","text/markdown","Isolated streaming fixture".getBytes(java.nio.charset.StandardCharsets.UTF_8)){
            @Override public byte[] getBytes(){throw new AssertionError("Whole-file byte allocation is forbidden");}
        };
        var response=mvc.perform(multipart("/api/v1/assets").file(file).param("purpose","SUBMISSION").header("Authorization","Bearer "+u.accessToken())).andReturn().getResponse();
        assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(201);
        assertThat(json.tree(response.getContentAsString()).path("sha256").asText()).isEqualTo(Json.hash("Isolated streaming fixture"));
    }
    @Test void uploadAdmissionIsBoundedBeforeBodyParsingAndReleasesCapacity(){
        var gate=new UploadAdmission(1);Actor a=new Actor("a","fixture","USER"),b=new Actor("b","fixture","USER");
        var req=new MockHttpServletRequest("POST","/api/v1/assets");
        try(var lease=gate.acquire(a,req)){assertThatThrownBy(()->gate.acquire(a,req)).isInstanceOf(ApiException.class);assertThatThrownBy(()->gate.acquire(b,req)).isInstanceOf(ApiException.class);}
        try(var lease=gate.acquire(b,req)){assertThat(lease).isNotNull();}
        req.setContent(new byte[0]);req.addHeader("Content-Length",60L*1024*1024);
        // Mock request length follows its actual body; exercise the real header accessor explicitly.
        var tooLarge=new MockHttpServletRequest("POST","/api/v1/assets"){@Override public long getContentLengthLong(){return 60L*1024*1024;}};
        assertThatThrownBy(()->gate.acquire(a,tooLarge)).isInstanceOfSatisfying(ApiException.class,e->assertThat(e.status.value()).isEqualTo(413));
    }
}
