package io.openbenchhub.controlled;

import io.openbenchhub.auth.*;
import io.openbenchhub.benchmark.*;
import io.openbenchhub.common.*;
import io.openbenchhub.storage.*;
import io.openbenchhub.submission.*;
import jakarta.validation.constraints.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Instant;
import java.util.*;
import java.util.zip.*;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import static io.openbenchhub.common.Db.*;

@Service
public class ControlledService {
    @Autowired private io.openbenchhub.model.ModelIdentityService identities;
    private final Db db;private final Json json;private final SuiteService suites;private final ProviderClient provider;private final BenchmarkService benchmarks;
    private final SubmissionService submissionService;private final Submissions submissions;private final AssetService assets;private final LocalStorage storage;private final Audit audit;
    public ControlledService(Db db,Json json,SuiteService suites,ProviderClient provider,BenchmarkService benchmarks,SubmissionService submissionService,Submissions submissions,AssetService assets,LocalStorage storage,Audit audit){this.db=db;this.json=json;this.suites=suites;this.provider=provider;this.benchmarks=benchmarks;this.submissionService=submissionService;this.submissions=submissions;this.assets=assets;this.storage=storage;this.audit=audit;}
    public record RunInput(@NotBlank @Size(max=36) String suiteId,@NotBlank @Size(max=36) String modelId,@NotBlank @Size(max=36) String harnessId) {}
    public record ItemView(String id,String versionId,String status,@io.swagger.v3.oas.annotations.media.Schema(nullable=true) String submissionId,
        @io.swagger.v3.oas.annotations.media.Schema(nullable=true) String errorCode,@io.swagger.v3.oas.annotations.media.Schema(nullable=true) Long inputTokens,
        @io.swagger.v3.oas.annotations.media.Schema(nullable=true) Long outputTokens,long reservedTokens,@io.swagger.v3.oas.annotations.media.Schema(nullable=true) String providerRequestId) {}
    public record RunView(String id,String suiteId,String modelId,String harnessId,String status,Instant createdAt,List<ItemView> items) {}
    public record Work(String itemId,String runId,String ownerId,String versionId,SuiteService.ModelView model,SuiteService.HarnessView harness) {}
    @Transactional public RunView create(Actor actor,String key,RunInput input){
        actor.requireAdmin();if(!key.matches("[A-Za-z0-9_-]{8,80}"))throw ApiException.bad("Invalid Idempotency-Key");
        String hash=Json.hash(json.canonical(input));var old=db.jdbc.queryForList("select * from controlled_runs where owner_id=? and idempotency_key=?",actor.id(),key);
        if(!old.isEmpty()){if(!str(old.getFirst(),"request_hash").equals(hash))throw ApiException.conflict("Idempotency key reused");return detail(actor,str(old.getFirst(),"id"));}
        var model=suites.model(input.modelId);if(!model.enabled() || !provider.supports(model.provider()))throw ApiException.conflict("Provider is not configured for this model");
        var harness=suites.harness(input.harnessId);var suite=suites.rankingSuite(input.suiteId);
        for(var m:suite.definition().members()){
            var v=benchmarks.published(m.versionId());var spec=benchmarks.spec(v);
            if(spec.category()==BenchmarkSpec.Category.MULTIMODAL)throw ApiException.conflict("当前平台调用尚未支持视觉或生图模型，请使用自己的 Agent 完成多模态测试。");
            if(spec.permissions().network())throw ApiException.bad("This harness is a single response without browser or network tools; use an offline benchmark track");
            if(spec.limits().maxSeconds()<60)throw ApiException.bad("Controlled Responses harness requires a time limit of at least 60 seconds");
            if(spec.output().kind()==BenchmarkSpec.OutputKind.FILES && spec.output().requiredFiles().isEmpty())throw ApiException.bad("File outputs must name their required files");
        }
        String id=id();db.jdbc.update("insert into controlled_runs(id,owner_id,suite_id,model_id,harness_id,status,idempotency_key,request_hash,created_at) values (?,?,?,?,?,'QUEUED',?,?,?)",id,actor.id(),input.suiteId,input.modelId,input.harnessId,key,hash,now());
        for(var m:suite.definition().members())db.jdbc.update("insert into controlled_run_items(id,run_id,version_id,status) values (?,?,?,'QUEUED')",id(),id,m.versionId());
        audit.record(actor.id(),"CONTROLLED_RUN_REQUESTED",id,"Single response; no tools; one attempt per item");return detail(actor,id);
    }
    @Transactional public Work claim(){
        if(!provider.enabled())return null;
        var rows=db.jdbc.queryForList("select r.* from controlled_runs r where r.status in ('QUEUED','RUNNING') and not exists(select 1 from controlled_run_items busy where busy.run_id=r.id and busy.status='RUNNING') and exists(select 1 from controlled_run_items pending where pending.run_id=r.id and pending.status='QUEUED') order by r.created_at,r.id limit 1 for update skip locked");
        if(rows.isEmpty())return null;var r=rows.getFirst();String runId=str(r,"id");
        var item=db.one("select * from controlled_run_items where run_id=? and status='QUEUED' order by id limit 1 for update",runId);
        db.jdbc.update("update controlled_runs set status='RUNNING' where id=?",runId);db.jdbc.update("update controlled_run_items set status='RUNNING',started_at=? where id=?",now(),str(item,"id"));
        db.rankingsChanged();return new Work(str(item,"id"),runId,str(r,"owner_id"),str(item,"version_id"),suites.model(str(r,"model_id")),suites.harness(str(r,"harness_id")));
    }
    public String prompt(Work w) throws IOException {
        var v=benchmarks.published(w.versionId);var s=benchmarks.spec(v);StringBuilder text=new StringBuilder();
        if(s.category()==BenchmarkSpec.Category.MULTIMODAL)throw new ProviderClient.Failure("UNSUPPORTED_MULTIMODAL_PROVIDER");
        text.append("Complete the following fixed benchmark. Return only the requested output.\n").append(s.prompt()).append("\nOutput specification: ").append(json.write(s.output()));
        if(s.output().kind()==BenchmarkSpec.OutputKind.FILES)text.append("\nReturn a JSON object whose keys are exactly the required relative file paths and whose values are UTF-8 source file contents. No Markdown fences.");
        if(s.output().kind()==BenchmarkSpec.OutputKind.STATIC_SITE)text.append("\nReturn a single HTML document with inline CSS and JavaScript. No Markdown fences.");
        text.append("\nEvaluation instructions: ").append(s.evaluation().instructions());
        // Only frozen public resources enter prompts. Hidden grader definitions never enter this service.
        for(String id:s.resourceIds()){
            var a=assets.readable(id,null);if(!Set.of("text/plain","text/markdown","application/json","text/csv").contains(a.mediaType))throw new ProviderClient.Failure("UNSUPPORTED_RESOURCE");
            if(a.sizeBytes>100000)throw new ProviderClient.Failure("RESOURCE_LIMIT");
            storage.verify(a);text.append("\nResource ").append(a.filename).append(":\n").append(Files.readString(storage.blob(id),StandardCharsets.UTF_8));
        }
        if(text.length()>150000)throw new ProviderClient.Failure("PROMPT_LIMIT");return text.toString();
    }
    @Transactional public void reserve(Work w,long input){
        var r=db.one("select * from controlled_runs where id=? for update",w.runId);var item=db.one("select * from controlled_run_items where id=? for update",w.itemId);
        if(!str(r,"status").equals("RUNNING") || !str(item,"status").equals("RUNNING"))throw new ProviderClient.Failure("RUN_CANCELLED");
        var v=benchmarks.published(w.versionId);long reserve=input+w.harness.configuration().maxOutputTokens();
        long already=db.jdbc.queryForObject("select coalesce(sum(case when input_tokens is not null then input_tokens+output_tokens else reserved_tokens end),0) from controlled_run_items where run_id=?",Long.class,w.runId);
        if(reserve>benchmarks.spec(v).limits().maxTokens() || already+reserve>w.harness.configuration().maxTotalTokens())throw new ProviderClient.Failure("TOKEN_BUDGET_EXCEEDED");
        db.jdbc.update("update controlled_run_items set reserved_tokens=? where id=?",reserve,w.itemId);
    }
    @Transactional public void success(Work w,ProviderClient.Output output,long seconds) throws IOException {
        var r=db.one("select * from controlled_runs where id=? for update",w.runId);var item=db.one("select * from controlled_run_items where id=? for update",w.itemId);
        if(!str(r,"status").equals("RUNNING") || !str(item,"status").equals("RUNNING"))return;
        var v=benchmarks.published(w.versionId);var spec=benchmarks.spec(v);
        if(output.inputTokens()+output.outputTokens()>((Number)item.get("reserved_tokens")).longValue())throw new ProviderClient.Failure("USAGE_EXCEEDS_RESERVATION");
        if(seconds>spec.limits().maxSeconds())throw new ProviderClient.Failure("TIME_BUDGET_EXCEEDED");
        var actor=actor(w.ownerId);String asset=null,text=output.text();
        if(spec.output().kind()!=BenchmarkSpec.OutputKind.TEXT){
            byte[] data;
            if(spec.output().kind()==BenchmarkSpec.OutputKind.STATIC_SITE){if(!text.stripLeading().startsWith("<"))throw new ProviderClient.Failure("INVALID_OUTPUT");data=text.getBytes(StandardCharsets.UTF_8);}
            else data=files(text,spec.output().requiredFiles());
            asset=assets.upload(actor,"SUBMISSION",new BytesFile(spec.output().kind()==BenchmarkSpec.OutputKind.STATIC_SITE?"index.html":"source.zip",data)).id();text=null;
        }
        var run=new RunConfig(w.model.modelKey(),w.model.provider(),w.harness.name(),w.harness.revision(),1,false,false,seconds,output.inputTokens()+output.outputTokens(),"Platform controlled single response; no tool use. Provider request: "+output.requestId());
        var created=submissionService.create(actor,w.versionId,"controlled-"+w.itemId,new SubmissionService.CreateInput(v.manifestHash,run,text,asset));
        if(w.model.modelIdentityId()!=null)identities.correct(actor,created.id(),new io.openbenchhub.model.ModelIdentityService.AssignmentInput(w.model.modelIdentityId(),"Bound to the administrator selected controlled execution catalog"));
        var entity=submissions.findById(created.id()).orElseThrow();entity.provenance="PLATFORM_CONTROLLED";entity.leaderboardEligibility="SUITE_CANDIDATE";submissions.saveAndFlush(entity);
        submissionService.seal(actor,created.id());
        db.jdbc.update("update controlled_run_items set status='COMPLETED',submission_id=?,input_tokens=?,output_tokens=?,provider_request_id=?,finished_at=? where id=?",created.id(),output.inputTokens(),output.outputTokens(),output.requestId(),now(),w.itemId);finishRun(w.runId);
    }
    private byte[] files(String text,List<String> required)throws IOException {
        com.fasterxml.jackson.databind.JsonNode node;
        try{node=json.tree(text);}catch(Exception ex){throw new ProviderClient.Failure("INVALID_OUTPUT");}
        Set<String> keys=new HashSet<>();node.fieldNames().forEachRemaining(keys::add);if(!node.isObject() || !keys.equals(new HashSet<>(required)))throw new ProviderClient.Failure("INVALID_OUTPUT");
        var buffer=new ByteArrayOutputStream();try(var zip=new ZipOutputStream(buffer)){for(String name:required){LocalStorage.validatePath(name);if(!node.path(name).isTextual())throw new ProviderClient.Failure("INVALID_OUTPUT");zip.putNextEntry(new ZipEntry(name));zip.write(node.path(name).asText().getBytes(StandardCharsets.UTF_8));zip.closeEntry();}}return buffer.toByteArray();
    }
    @Transactional public void failure(Work w,String code){
        var r=db.one("select * from controlled_runs where id=? for update",w.runId);
        if(Set.of("FAILED","CANCELLED","COMPLETED").contains(str(r,"status")))return;
        db.jdbc.update("update controlled_run_items set status='FAILED',error_code=?,finished_at=? where id=? and status='RUNNING'",code,now(),w.itemId);
        // A timed-out provider request may still be billable. Never automatically retry or release its reservation.
        db.jdbc.update("update controlled_run_items set status='CANCELLED',error_code='RUN_STOPPED',finished_at=? where run_id=? and status='QUEUED'",now(),w.runId);
        db.jdbc.update("update controlled_runs set status='FAILED',finished_at=? where id=?",now(),w.runId);db.rankingsChanged();
    }
    private void finishRun(String id){if(db.jdbc.queryForObject("select count(*) from controlled_run_items where run_id=? and status in ('QUEUED','RUNNING')",Integer.class,id)==0)db.jdbc.update("update controlled_runs set status='COMPLETED',finished_at=? where id=?",now(),id);}
    @Transactional public void cancel(Actor actor,String id){var r=db.one("select * from controlled_runs where id=? for update",id);actor.requireOwner(str(r,"owner_id"));if(!Set.of("QUEUED","RUNNING").contains(str(r,"status")))throw ApiException.conflict("Run already stopped");db.jdbc.update("update controlled_runs set status='CANCELLED',finished_at=? where id=?",now(),id);db.jdbc.update("update controlled_run_items set status='CANCELLED',error_code='USER_CANCELLED',finished_at=? where run_id=? and status in ('QUEUED','RUNNING')",now(),id);audit.record(actor.id(),"CONTROLLED_RUN_CANCELLED",id,"In-flight provider charges may remain uncertain");}
    @Transactional public void recover(){
        var rows=db.jdbc.queryForList("select * from controlled_run_items where status='RUNNING' and started_at < UTC_TIMESTAMP(6)-interval 5 minute for update skip locked");
        for(var r:rows){db.jdbc.update("update controlled_run_items set status='FAILED',error_code='INTERRUPTED_UNCERTAIN',finished_at=? where id=?",now(),str(r,"id"));db.jdbc.update("update controlled_run_items set status='CANCELLED',error_code='RUN_STOPPED',finished_at=? where run_id=? and status='QUEUED'",now(),str(r,"run_id"));db.jdbc.update("update controlled_runs set status='FAILED',finished_at=? where id=?",now(),str(r,"run_id"));}
        if(!rows.isEmpty())db.rankingsChanged();
    }
    public RunView detail(Actor actor,String id){var r=db.one("select * from controlled_runs where id=?",id);actor.requireOwner(str(r,"owner_id"));return view(r);}
    public PageResult<RunView> mine(Actor actor,int page,int size){int start=offset(page,size);long count=db.jdbc.queryForObject("select count(*) from controlled_runs where owner_id=?",Long.class,actor.id());return new PageResult<>(db.jdbc.queryForList("select * from controlled_runs where owner_id=? order by created_at desc,id limit ? offset ?",actor.id(),size,start).stream().map(this::view).toList(),page,size,count,(int)((count+size-1)/size));}
    private RunView view(Map<String,Object> r){var items=db.jdbc.queryForList("select * from controlled_run_items where run_id=? order by id",str(r,"id")).stream().map(i->new ItemView(str(i,"id"),str(i,"version_id"),str(i,"status"),str(i,"submission_id"),str(i,"error_code"),number(i,"input_tokens"),number(i,"output_tokens"),((Number)i.get("reserved_tokens")).longValue(),str(i,"provider_request_id"))).toList();return new RunView(str(r,"id"),str(r,"suite_id"),str(r,"model_id"),str(r,"harness_id"),str(r,"status"),instant(r,"created_at"),items);}
    private Long number(Map<String,Object> r,String field){return r.get(field)==null?null:((Number)r.get(field)).longValue();}
    private Actor actor(String id){var r=db.one("select * from user_accounts where id=? and disabled=false",id);return new Actor(id,str(r,"login"),str(r,"role"));}
    private record BytesFile(String filename,byte[] bytes) implements MultipartFile {
        public String getName(){return "file";}public String getOriginalFilename(){return filename;}public String getContentType(){return "application/octet-stream";}public boolean isEmpty(){return bytes.length==0;}public long getSize(){return bytes.length;}public byte[] getBytes(){return bytes;}public InputStream getInputStream(){return new ByteArrayInputStream(bytes);}public void transferTo(File destination)throws IOException{Files.write(destination.toPath(),bytes);}
    }
}
