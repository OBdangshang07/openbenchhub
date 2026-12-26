package io.openbenchhub;

import io.openbenchhub.auth.Actor;
import io.openbenchhub.benchmark.BenchmarkSpec;
import io.openbenchhub.common.*;
import io.openbenchhub.model.ModelIdentityService;
import io.openbenchhub.submission.*;
import java.math.BigDecimal;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import static io.openbenchhub.common.Db.*;
import static org.assertj.core.api.Assertions.*;

/** Real, independently committed MySQL transactions exercise the pending-name uniqueness race. */
@SpringBootTest @ActiveProfiles("test")
class ModelIdentityConcurrencyTest {
    @Autowired Db db;@Autowired Json json;@Autowired SubmissionService submissions;@Autowired ModelIdentityService models;
    @Test void concurrentFirstUploadsReuseOnePendingIdentity()throws Exception {
        String owner=id(),family=id(),version=id();
        db.jdbc.update("insert into user_accounts(id,created_at,login,password_hash,role,disabled,display_name) values (?,?,?,'unused-fixture','USER',false,'Synthetic concurrency fixture')",owner,now(),"race-"+owner);
        var actor=new Actor(owner,"fixture","USER");
        var spec=new BenchmarkSpec("Synthetic pending identity concurrency","No model call",BenchmarkSpec.Category.WRITING,BenchmarkSpec.Kind.HOSTED,"Fixture","CC0-1.0","test",null,null,List.of("test-fixture"),List.of(),new BenchmarkSpec.Output(BenchmarkSpec.OutputKind.TEXT,List.of()),new BenchmarkSpec.Permissions(false,false,false,List.of()),new BenchmarkSpec.Limits(100,1,1000),new BenchmarkSpec.EvaluationRule(BenchmarkSpec.EvaluationMode.HUMAN_RUBRIC,List.of(new BenchmarkSpec.Criterion("quality","Quality","Fixture",new BigDecimal("100"))),"Fixture"));
        db.jdbc.update("insert into benchmarks values (?,?,?,?,true)",family,now(),owner,"race-"+family);
        db.jdbc.update("insert into benchmark_versions(id,created_at,benchmark_id,number,status,title,category,kind,spec_json,manifest_hash,review_note,published_at,revision) values (?,?,?,'1.0.0','PUBLISHED',?,'WRITING','HOSTED',?,?,'',?,0)",version,now(),family,spec.title(),json.write(spec),Json.hash(version),now());
        String name="Concurrent Model "+id();var start=new CountDownLatch(1);var executor=Executors.newFixedThreadPool(6);
        try {var tasks=new ArrayList<Future<SubmissionService.View>>();for(int n=0;n<6;n++){final int index=n;tasks.add(executor.submit(()->{start.await();String spelling=index%2==0?name:name.toLowerCase(Locale.ROOT).replace(' ','-');var run=new RunConfig(spelling,"Fixture","Agent","v1",1,false,false,1,1,"Synthetic race");return submissions.create(actor,version,"race-"+id(),new SubmissionService.CreateInput(Json.hash(version),run,"Synthetic draft",null));}));}start.countDown();var ids=new HashSet<String>();var identities=new HashSet<String>();for(var task:tasks){var result=task.get(30,TimeUnit.SECONDS);ids.add(result.id());identities.add(result.modelIdentity().id());assertThat(result.modelIdentity().status()).isEqualTo("PENDING");}assertThat(ids).hasSize(6);assertThat(identities).hasSize(1);
        }finally{executor.shutdownNow();}
    }
}
