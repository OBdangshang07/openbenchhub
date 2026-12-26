package io.openbenchhub;

import io.openbenchhub.auth.AuthService;
import io.openbenchhub.common.Db;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import static org.assertj.core.api.Assertions.*;

/** Isolated MySQL measurements; synthetic payloads are not public model results. */
@SpringBootTest @ActiveProfiles("test")
class RankingProjectionIntegrationTest {
    @Autowired Db db;@Autowired AuthService auth;
    @Test void measureWideVersusRankingProjection()throws Exception{
        var u=auth.register("perf_"+UUID.randomUUID().toString().replace("-",""),"abcdef");String b=Db.id(),v=Db.id();
        db.jdbc.update("insert into benchmarks values (?,?,?,?,true)",b,Db.now(),u.user().id(),"perf-"+b);
        db.jdbc.update("insert into benchmark_versions(id,created_at,benchmark_id,number,status,title,category,kind,spec_json,review_note,revision) values (?,?,?,'1','DRAFT','Isolated query measurement','WRITING','HOSTED','{}','',0)",v,Db.now(),b);
        for(int n=0;n<60;n++)db.jdbc.update("insert into submissions(id,created_at,version_id,owner_id,status,idempotency_key,request_hash,run_config_json,provenance,leaderboard_eligibility,text_content,moderation_note,revision) values (?,?,?,?,'DRAFT',?,?,'{}','SELF_REPORTED','COMMUNITY_ONLY',?,'',0)",Db.id(),Db.now(),v,u.user().id(),"perf-"+n,"0".repeat(64),"隔离性能样本".repeat(12000));
        String broad="select s.*,a.model_identity_id from submissions s left join submission_model_assignments a on a.submission_id=s.id where s.version_id=?";
        String narrow="select s.id,s.owner_id,s.version_id,s.run_config_json,a.model_identity_id from submissions s left join submission_model_assignments a on a.submission_id=s.id where s.version_id=?";
        var timings=new LinkedHashMap<String,List<Double>>();var bytes=new LinkedHashMap<String,Long>();
        for(var query:Map.of("wide",broad,"projection",narrow).entrySet()){
            db.jdbc.queryForList(query.getValue(),v);var samples=new ArrayList<Double>();
            for(int n=0;n<5;n++){long start=System.nanoTime();var rows=db.jdbc.queryForList(query.getValue(),v);samples.add((System.nanoTime()-start)/1_000_000.0);assertThat(rows).hasSize(60);bytes.put(query.getKey(),rows.stream().flatMap(r->r.values().stream()).filter(Objects::nonNull).mapToLong(x->x.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8).length).sum());}
            timings.put(query.getKey(),samples);
        }
        assertThat(bytes.get("projection")).isLessThan(bytes.get("wide")/100);
        var report=Map.of("environment","isolated real MySQL; 60 synthetic long-text rows; no production capacity claim","samplesMilliseconds",timings,"materializedValueBytes",bytes);
        Path output=Path.of("target/ranking-projection-measurement.json");Files.writeString(output,new com.fasterxml.jackson.databind.ObjectMapper().writerWithDefaultPrettyPrinter().writeValueAsString(report));
    }
}
