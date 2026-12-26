package io.openbenchhub.community;

import io.openbenchhub.auth.Actor;
import io.openbenchhub.benchmark.BenchmarkService;
import io.openbenchhub.common.*;
import io.openbenchhub.submission.SubmissionService;
import java.time.Instant;
import java.util.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import static io.openbenchhub.common.Db.*;

/** Private management projections; published manifests and sealed artifacts are never edited here. */
@RestController @RequestMapping("/api/v1/admin/content")
public class AdminContentController {
    private final Db db; private final BenchmarkService versions; private final SubmissionService submissions;
    public AdminContentController(Db db,BenchmarkService versions,SubmissionService submissions){this.db=db;this.versions=versions;this.submissions=submissions;}
    public record Owner(String id,String login,String displayName) {}
    public record Event(String action,String note,String actorName,Instant createdAt) {}
    public record Summary(long pendingVersions,long publishedVersions,long publishedSubmissions,long hiddenSubmissions,long draftSubmissions) {}
    public record VersionItem(String id,String slug,String number,String title,String category,String status,Owner owner,Instant createdAt,long submissions,String evaluationMode,String graderStatus) {}
    public record SubmissionItem(String id,String versionId,String versionTitle,String versionNumber,String versionStatus,String model,String status,Owner owner,Instant createdAt,String moderationNote) {}
    public record VersionDetail(BenchmarkService.VersionView version,Owner owner,String graderStatus,List<Event> history) {}
    public record SubmissionDetail(SubmissionService.View submission,BenchmarkService.VersionView version,Owner owner,String moderationNote,List<Event> history) {}
    private long count(String sql,Object...args){return db.jdbc.queryForObject(sql,Long.class,args);}
    @GetMapping("/summary") public Summary summary(@AuthenticationPrincipal Actor actor){actor.requireAdmin();return new Summary(
        count("select count(*) from benchmark_versions where status='IN_REVIEW'"),count("select count(*) from benchmark_versions where status='PUBLISHED'"),
        count("select count(*) from submissions where status='SEALED'"),count("select count(*) from submissions where status='HIDDEN'"),count("select count(*) from submissions where status='DRAFT'"));}
    private String search(String q){if(q.length()>100)throw ApiException.bad("搜索内容最多 100 字符。");return "%"+q.strip().replace("!","!!").replace("%","!%").replace("_","!_")+"%";}
    private void status(String status,Set<String> allowed){if(!status.isEmpty()&&!allowed.contains(status))throw ApiException.bad("不支持的内容状态。");}
    private Owner owner(Map<String,Object> r){return new Owner(str(r,"owner_id"),str(r,"login"),str(r,"display_name"));}
    private String grader(Map<String,Object> r){
        String mode=str(r,"mode");
        if("EXTERNAL_INDEX".equals(str(r,"kind"))||Set.of("HUMAN_RUBRIC","HUMAN_PAIRWISE").contains(mode))return "NOT_REQUIRED";
        boolean ready="NUMERIC_EXACT".equals(mode)?Boolean.TRUE.equals(r.get("numeric_ready"))||r.get("numeric_ready") instanceof Number n&&n.intValue()>0:((Number)r.get("grader_count")).intValue()>0;
        return ready?"CONFIGURED":"MISSING";
    }
    private static final String VERSION_FROM=" from benchmark_versions v join benchmarks b on b.id=v.benchmark_id join user_accounts u on u.id=b.owner_id";
    private static final String VERSION_SELECT="select v.id,v.number,v.title,v.category,v.status,v.kind,v.created_at,b.slug,b.owner_id,u.login,u.display_name,json_unquote(json_extract(v.spec_json,'$.evaluation.mode')) mode,(v.answer_key_json is not null) numeric_ready,(select count(*) from grader_configs g where g.version_id=v.id) grader_count,(select count(*) from effective_submissions s where s.version_id=v.id) submission_count";
    @GetMapping("/versions") public PageResult<VersionItem> versions(@AuthenticationPrincipal Actor actor,@RequestParam(defaultValue="")String q,@RequestParam(defaultValue="")String status,@RequestParam(defaultValue="0")int page,@RequestParam(defaultValue="20")int size){
        actor.requireAdmin();int start=offset(page,size);status(status,Set.of("DRAFT","IN_REVIEW","REJECTED","PUBLISHED","WITHDRAWN"));String pattern=search(q);
        String where=" where (?='' or v.status=?) and (v.title like ? escape '!' or b.slug like ? escape '!' or v.id like ? escape '!' or u.login like ? escape '!' or u.display_name like ? escape '!')";
        Object[] args={status,status,pattern,pattern,pattern,pattern,pattern};long total=count("select count(*)"+VERSION_FROM+where,args);
        var params=new ArrayList<>(Arrays.asList(args));params.add(size);params.add(start);
        var rows=db.jdbc.queryForList(VERSION_SELECT+VERSION_FROM+where+" order by v.created_at desc,v.id limit ? offset ?",params.toArray());
        var items=rows.stream().map(r->new VersionItem(str(r,"id"),str(r,"slug"),str(r,"number"),str(r,"title"),str(r,"category"),str(r,"status"),owner(r),instant(r,"created_at"),((Number)r.get("submission_count")).longValue(),str(r,"mode"),grader(r))).toList();
        return new PageResult<>(items,page,size,total,(int)((total+size-1)/size));
    }
    @GetMapping("/versions/{id}") public VersionDetail version(@AuthenticationPrincipal Actor actor,@PathVariable String id){actor.requireAdmin();var row=db.one(VERSION_SELECT+VERSION_FROM+" where v.id=?",id);return new VersionDetail(versions.detail(id,actor),owner(row),grader(row),history(id));}
    private static final String SUBMISSION_FROM=" from effective_submissions s join benchmark_versions v on v.id=s.version_id join user_accounts u on u.id=s.owner_id";
    @GetMapping("/submissions") public PageResult<SubmissionItem> submissions(@AuthenticationPrincipal Actor actor,@RequestParam(defaultValue="")String q,@RequestParam(defaultValue="")String status,@RequestParam(defaultValue="")String versionId,@RequestParam(defaultValue="0")int page,@RequestParam(defaultValue="20")int size){
        actor.requireAdmin();int start=offset(page,size);status(status,Set.of("DRAFT","SEALED","HIDDEN","OWNER_HIDDEN"));String pattern=search(q);if(versionId.length()>36)throw ApiException.bad("版本 ID 无效。");
        String where=" where s.status<>'DELETED' and (?='' or s.status=?) and (?='' or s.version_id=?) and (v.title like ? escape '!' or s.id like ? escape '!' or json_unquote(json_extract(s.run_config_json,'$.model')) like ? escape '!' or u.login like ? escape '!' or u.display_name like ? escape '!')";
        Object[] args={status,status,versionId,versionId,pattern,pattern,pattern,pattern,pattern};long total=count("select count(*)"+SUBMISSION_FROM+where,args);
        var params=new ArrayList<>(Arrays.asList(args));params.add(size);params.add(start);
        var rows=db.jdbc.queryForList("select s.id,s.version_id,s.owner_id,s.status,s.created_at,s.moderation_note,u.login,u.display_name,v.title,v.number,v.status version_status,json_unquote(json_extract(s.run_config_json,'$.model')) model"+SUBMISSION_FROM+where+" order by s.created_at desc,s.id limit ? offset ?",params.toArray());
        var items=rows.stream().map(r->new SubmissionItem(str(r,"id"),str(r,"version_id"),str(r,"title"),str(r,"number"),str(r,"version_status"),str(r,"model"),str(r,"status"),owner(r),instant(r,"created_at"),str(r,"moderation_note"))).toList();
        return new PageResult<>(items,page,size,total,(int)((total+size-1)/size));
    }
    @GetMapping("/submissions/{id}") public SubmissionDetail submission(@AuthenticationPrincipal Actor actor,@PathVariable String id){actor.requireAdmin();var row=db.one("select s.owner_id,s.version_id,s.moderation_note,u.login,u.display_name"+SUBMISSION_FROM+" where s.id=?",id);return new SubmissionDetail(submissions.detail(id,actor),versions.detail(str(row,"version_id"),actor),owner(row),str(row,"moderation_note"),history(id));}
    private List<Event> history(String id){return db.jdbc.queryForList("select e.action,e.note,e.created_at,coalesce(nullif(u.display_name,''),u.login) actor_name from audit_events e join user_accounts u on u.id=e.actor_id where e.subject_id=? order by e.created_at desc,e.id desc limit 30",id).stream().map(r->new Event(str(r,"action"),str(r,"note"),str(r,"actor_name"),instant(r,"created_at"))).toList();}
}
