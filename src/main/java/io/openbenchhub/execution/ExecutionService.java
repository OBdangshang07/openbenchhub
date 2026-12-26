package io.openbenchhub.execution;

import io.openbenchhub.auth.*;
import io.openbenchhub.benchmark.*;
import io.openbenchhub.common.*;
import io.openbenchhub.review.*;
import io.openbenchhub.storage.*;
import io.openbenchhub.submission.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.*;
import java.time.Instant;
import java.sql.Timestamp;
import java.util.*;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static io.openbenchhub.common.Db.*;

/** The queue is itself transactional MySQL state: no database/broker dual-write window. */
@Service
public class ExecutionService {
    private final Db db; private final Json json; private final GraderService graders; private final Submissions submissions;
    private final Versions versions; private final Assets assets; private final Evaluations evaluations; private final Audit audit;
    public ExecutionService(Db db,Json json,GraderService graders,Submissions submissions,Versions versions,Assets assets,Evaluations evaluations,Audit audit) { this.db=db;this.json=json;this.graders=graders;this.submissions=submissions;this.versions=versions;this.assets=assets;this.evaluations=evaluations;this.audit=audit; }
    public record WorkerInput(@NotBlank @Size(max=100) String name,@NotNull GraderService.Runtime profile) {}
    public record WorkerCredential(String id,String name,String profile,String token) {}
    public record WorkerView(String id,String name,String profile,boolean enabled,@io.swagger.v3.oas.annotations.media.Schema(nullable=true) Instant lastSeenAt) {}
    public record Attempt(int number,String workerId,Instant startedAt,@io.swagger.v3.oas.annotations.media.Schema(nullable=true) Instant finishedAt,@io.swagger.v3.oas.annotations.media.Schema(nullable=true) String outcome) {}
    public record JobView(String id,String submissionId,String versionId,String kind,String profile,String status,int attempt,int maxAttempts,
        @io.swagger.v3.oas.annotations.media.Schema(nullable=true) String failureCode,Instant createdAt,
        @io.swagger.v3.oas.annotations.media.Schema(nullable=true) Instant finishedAt,List<Attempt> attempts) {}
    public record Lease(String jobId,String leaseToken,Instant leaseUntil,int attempt,GraderService.Config config,String assetId,String assetSha256,String assetFilename) {}
    public record Claim(@io.swagger.v3.oas.annotations.media.Schema(nullable=true) Lease job,int retryAfterSeconds) {}
    public enum Outcome { COMPLETED, INFRA_ERROR }
    public enum CaseStatus { PASSED, WRONG_ANSWER, TIME_LIMIT, MEMORY_LIMIT, RUNTIME_ERROR, OUTPUT_LIMIT, STARTUP_ERROR }
    public record CaseResult(@NotNull CaseStatus status,@Min(0) @Max(600000) long wallMilliseconds) {}
    public record Completion(@NotNull Outcome outcome,@NotNull @Size(max=100) List<@Valid CaseResult> cases,
        @NotBlank @Pattern(regexp="[a-z0-9./:_-]+@sha256:[0-9a-f]{64}") @Size(max=240) String image,
        @NotBlank @Pattern(regexp="runsc") String isolation) {}
    public void enqueue(Submission s,BenchmarkVersion v) {
        var config=graders.config(v.id); String id=id();
        db.jdbc.update("insert into execution_jobs(id,submission_id,owner_id,version_id,kind,profile,status,attempt,max_attempts,created_at) values (?,?,?,?,?,?,'QUEUED',0,3,?)",id,s.id,s.ownerId,v.id,config.kind().name(),config.runtime().name(),now());
    }
    public boolean online() { return db.jdbc.queryForObject("select count(*) from workers where enabled=true and last_seen_at > UTC_TIMESTAMP(6)-interval 90 second",Integer.class)>0; }
    @Transactional public WorkerCredential register(Actor actor,WorkerInput input) {
        actor.requireAdmin(); String id=id(),token=secret(); db.jdbc.update("insert into workers(id,name,token_hash,profile,enabled,created_at) values (?,?,?,?,true,?)",id,input.name,Json.hash(token),input.profile.name(),now());
        audit.record(actor.id(),"WORKER_REGISTERED",id,input.profile.name());return new WorkerCredential(id,input.name,input.profile.name(),token);
    }
    public List<WorkerView> workers(Actor actor) { actor.requireAdmin(); return db.jdbc.query("select * from workers order by created_at desc",(rs,n)->new WorkerView(rs.getString("id"),rs.getString("name"),rs.getString("profile"),rs.getBoolean("enabled"),rs.getTimestamp("last_seen_at")==null?null:rs.getTimestamp("last_seen_at").toInstant())); }
    @Transactional public void revoke(Actor actor,String id) { actor.requireAdmin(); db.one("select id from workers where id=? for update",id);db.jdbc.update("update workers set enabled=false where id=?",id);audit.record(actor.id(),"WORKER_REVOKED",id,""); }
    private Map<String,Object> worker(String token) {
        if(token==null || token.length()<32 || token.length()>100) throw ApiException.forbidden();
        var rows=db.jdbc.queryForList("select * from workers where token_hash=? and enabled=true",Json.hash(token));
        if(rows.isEmpty()) throw ApiException.forbidden();return rows.getFirst();
    }
    @Transactional public Claim claim(String token) {
        var w=worker(token);String workerId=str(w,"id"); db.jdbc.update("update workers set last_seen_at=? where id=?",now(),workerId);
        var rows=db.jdbc.queryForList("select j.* from execution_jobs j join submissions s on s.id=j.submission_id join benchmark_versions v on v.id=j.version_id join benchmarks b on b.id=v.benchmark_id where j.status='QUEUED' and j.profile=? and s.status='SEALED' and v.status='PUBLISHED' and b.active=true order by j.created_at,j.id limit 1 for update skip locked",str(w,"profile"));
        if(rows.isEmpty()) return new Claim(null,5);
        var j=rows.getFirst();String jobId=str(j,"id"),lease=secret();Instant until=Instant.now().plusSeconds(60);int attempt=((Number)j.get("attempt")).intValue()+1;
        db.jdbc.update("update execution_jobs set status='RUNNING',attempt=?,worker_id=?,lease_hash=?,lease_until=?,failure_code=null,result_hash=null where id=?",attempt,workerId,Json.hash(lease),Timestamp.from(until),jobId);
        db.jdbc.update("insert into execution_attempts(job_id,number,worker_id,started_at) values (?,?,?,?)",jobId,attempt,workerId,now());
        var s=submissions.findById(str(j,"submission_id")).orElseThrow();var a=assets.findById(s.assetId).orElseThrow();
        return new Claim(new Lease(jobId,lease,until,attempt,graders.config(s.versionId),a.id,a.sha256,a.filename),5);
    }
    private Map<String,Object> leased(String workerToken,String jobId,String leaseToken,boolean running) {
        var w=worker(workerToken); var j=db.one("select * from execution_jobs where id=? for update",jobId);
        if(!str(w,"id").equals(str(j,"worker_id")) || !Json.hash(Objects.toString(leaseToken,"")).equals(str(j,"lease_hash"))) throw ApiException.forbidden();
        if(running && (!str(j,"status").equals("RUNNING") || instant(j,"lease_until").isBefore(Instant.now()))) throw ApiException.conflict("Lease expired or job stopped");
        return j;
    }
    @Transactional public Instant heartbeat(String workerToken,String id,String lease) {
        var j=leased(workerToken,id,lease,true);var started=db.one("select started_at from execution_attempts where job_id=? and number=?",id,j.get("attempt"));
        if(instant(started,"started_at").plusSeconds(3600).isBefore(Instant.now())) throw ApiException.conflict("Job exceeded its maximum wall-clock budget");
        requirePublicArtifact(j);
        Instant until=Instant.now().plusSeconds(60);db.jdbc.update("update execution_jobs set lease_until=? where id=?",Timestamp.from(until),id);
        db.jdbc.update("update workers set last_seen_at=? where id=?",now(),str(j,"worker_id"));return until;
    }
    private void requirePublicArtifact(Map<String,Object> job) {
        int count=db.jdbc.queryForObject("select count(*) from submissions s join benchmark_versions v on v.id=s.version_id join benchmarks b on b.id=v.benchmark_id where s.id=? and s.status='SEALED' and v.status='PUBLISHED' and b.active=true",Integer.class,job.get("submission_id"));
        if(count==0)throw ApiException.conflict("Artifact is no longer public");
    }
    @Transactional public String asset(String workerToken,String id,String lease) {
        var j=leased(workerToken,id,lease,true);
        requirePublicArtifact(j);
        return submissions.findById(str(j,"submission_id")).orElseThrow().assetId;
    }
    @Transactional public JobView complete(String workerToken,String id,String lease,Completion input) {
        var j=leased(workerToken,id,lease,false);String hash=Json.hash(json.canonical(input));
        if(str(j,"result_hash")!=null && str(j,"result_hash").equals(hash)) return view(j);
        if(!str(j,"status").equals("RUNNING") || instant(j,"lease_until").isBefore(Instant.now())) throw ApiException.conflict("Late or conflicting result");
        requirePublicArtifact(j);
        var s=submissions.findById(str(j,"submission_id")).orElseThrow();var v=versions.findById(s.versionId).orElseThrow();
        var c=graders.config(v.id);
        if(input.outcome==Outcome.INFRA_ERROR) {
            if(!input.cases.isEmpty()) throw ApiException.bad("Infrastructure failures cannot carry scores");
            db.jdbc.update("update execution_attempts set finished_at=?,outcome='INFRA_ERROR' where job_id=? and number=?",now(),id,j.get("attempt"));
            boolean terminal=((Number)j.get("attempt")).intValue()>=((Number)j.get("max_attempts")).intValue();
            db.jdbc.update("update execution_jobs set status=?,failure_code='INFRA_ERROR',result_hash=?,finished_at=? where id=?",terminal?"FAILED":"QUEUED",hash,terminal?now():null,id);
        } else {
            if(input.cases.size()!=c.cases().size()) throw ApiException.bad("Results must cover every frozen hidden test");
            long passed=input.cases.stream().filter(r->r.status==CaseStatus.PASSED).count();
            var e=new Evaluation();e.submissionId=s.id;e.versionId=v.id;e.evaluatorId="system:execution";e.method=c.kind().name()+"_V1";e.rubricHash=graders.publicConfig(v.id).commitment();e.status="COMPLETED";
            e.score=BigDecimal.valueOf(passed*100).divide(BigDecimal.valueOf(c.cases().size()),4,RoundingMode.HALF_UP);
            e.detailsJson=json.write(Map.of("cases",input.cases,"passed",passed,"total",c.cases().size(),"environment",Map.of("image",input.image,"isolation",input.isolation,"profile",str(j,"profile")),"scope","Artifact correctness; wall time includes process startup and is not a cross-host performance ranking"));evaluations.saveAndFlush(e);
            db.rankingsChanged();
            db.jdbc.update("update execution_attempts set finished_at=?,outcome='COMPLETED' where job_id=? and number=?",now(),id,j.get("attempt"));
            db.jdbc.update("update execution_jobs set status='SUCCEEDED',result_hash=?,finished_at=?,failure_code=null where id=?",hash,now(),id);
        }
        return view(db.one("select * from execution_jobs where id=?",id));
    }
    @Transactional public void cancel(Actor actor,String id) {
        var j=db.one("select * from execution_jobs where id=? for update",id);actor.requireOwner(str(j,"owner_id"));
        if(str(j,"status").equals("CANCELLED")) return;
        if(!Set.of("QUEUED","RUNNING").contains(str(j,"status"))) throw ApiException.conflict("Job already finished");
        db.jdbc.update("update execution_jobs set status='CANCELLED',failure_code='USER_CANCELLED',finished_at=? where id=?",now(),id);
        db.jdbc.update("update execution_attempts set finished_at=?,outcome='CANCELLED' where job_id=? and finished_at is null",now(),id);audit.record(actor.id(),"JOB_CANCELLED",id,"");
    }
    @Scheduled(fixedDelay=15000) @Transactional public void recover() {
        var rows=db.jdbc.queryForList("select * from execution_jobs where status='RUNNING' and lease_until < UTC_TIMESTAMP(6) for update skip locked");
        for(var j:rows) {
            String id=str(j,"id");boolean terminal=((Number)j.get("attempt")).intValue()>=((Number)j.get("max_attempts")).intValue();
            db.jdbc.update("update execution_attempts set finished_at=?,outcome='LEASE_EXPIRED' where job_id=? and number=?",now(),id,j.get("attempt"));
            db.jdbc.update("update execution_jobs set status=?,failure_code='LEASE_EXPIRED',lease_hash=null,result_hash=null,finished_at=? where id=?",terminal?"FAILED":"QUEUED",terminal?now():null,id);
        }
        db.jdbc.update("update execution_attempts a join execution_jobs j on j.id=a.job_id join submissions s on s.id=j.submission_id join benchmark_versions v on v.id=j.version_id join benchmarks b on b.id=v.benchmark_id set a.finished_at=UTC_TIMESTAMP(6),a.outcome='WITHDRAWN' where a.finished_at is null and (s.status<>'SEALED' or v.status<>'PUBLISHED' or b.active=false)");
        db.jdbc.update("update execution_jobs j join submissions s on s.id=j.submission_id join benchmark_versions v on v.id=j.version_id join benchmarks b on b.id=v.benchmark_id set j.status='CANCELLED',j.finished_at=UTC_TIMESTAMP(6),j.failure_code='WITHDRAWN' where j.status in ('QUEUED','RUNNING') and (s.status<>'SEALED' or v.status<>'PUBLISHED' or b.active=false)");
    }
    public JobView detail(Actor actor,String id) {var j=db.one("select * from execution_jobs where id=?",id);actor.requireOwner(str(j,"owner_id"));return view(j);}
    public PageResult<JobView> mine(Actor actor,int page,int size) {
        int start=offset(page,size);long count=db.jdbc.queryForObject("select count(*) from execution_jobs where owner_id=?",Long.class,actor.id());
        return new PageResult<>(db.jdbc.queryForList("select * from execution_jobs where owner_id=? order by created_at desc,id limit ? offset ?",actor.id(),size,start).stream().map(this::view).toList(),page,size,count,(int)((count+size-1)/size));
    }
    public String status(String submissionId) { var rows=db.jdbc.queryForList("select status from execution_jobs where submission_id=?",submissionId);return rows.isEmpty()?"GRADER_NOT_CONFIGURED":str(rows.getFirst(),"status"); }
    private JobView view(Map<String,Object> j) {
        var attempts=db.jdbc.queryForList("select * from execution_attempts where job_id=? order by number",str(j,"id")).stream().map(a->new Attempt(((Number)a.get("number")).intValue(),str(a,"worker_id"),instant(a,"started_at"),instant(a,"finished_at"),str(a,"outcome"))).toList();
        return new JobView(str(j,"id"),str(j,"submission_id"),str(j,"version_id"),str(j,"kind"),str(j,"profile"),str(j,"status"),((Number)j.get("attempt")).intValue(),((Number)j.get("max_attempts")).intValue(),str(j,"failure_code"),instant(j,"created_at"),instant(j,"finished_at"),attempts);
    }
    private static String secret() {byte[] bytes=new byte[32];new java.security.SecureRandom().nextBytes(bytes);return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);}
}
