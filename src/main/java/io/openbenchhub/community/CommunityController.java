package io.openbenchhub.community;

import io.openbenchhub.auth.*;
import io.openbenchhub.benchmark.*;
import io.openbenchhub.common.*;
import io.openbenchhub.submission.SubmissionService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.Instant;
import java.util.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import static io.openbenchhub.common.Db.*;

@RestController @RequestMapping("/api/v1")
public class CommunityController {
    private final Db db; private final BenchmarkService benchmarks; private final SubmissionService submissions;
    private final Audit audit; private final RequestLimits limits;
    public CommunityController(Db db, BenchmarkService benchmarks, SubmissionService submissions, Audit audit, RequestLimits limits) {
        this.db=db; this.benchmarks=benchmarks; this.submissions=submissions; this.audit=audit; this.limits=limits;
    }
    public record CollectionInput(@NotBlank @Pattern(regexp="[a-z0-9]+(?:-[a-z0-9]+)*") @Size(max=80) String slug,
        @NotBlank @Size(max=160) String title, @NotBlank @Size(max=4000) String description,
        @NotEmpty @Size(max=100) List<@NotBlank String> versionIds) {}
    public record CollectionView(String id, String slug, String title, String description, String status, List<BenchmarkService.VersionView> versions) {}
    public enum Target { VERSION, SUBMISSION }
    public record ReportInput(@NotNull Target targetType, @NotBlank @Size(max=36) String targetId, @NotBlank @Size(max=2000) String reason) {}
    public enum Resolution { RESOLVED, DISMISSED }
    public record ResolutionInput(@NotNull Resolution status, @NotBlank @Size(max=2000) String note) {}
    public record ReportView(String id, String targetType, String targetId, String reason, String status,
        @io.swagger.v3.oas.annotations.media.Schema(nullable=true) String resolution, Instant createdAt,
        @io.swagger.v3.oas.annotations.media.Schema(nullable=true) Instant resolvedAt) {}
    @PostMapping("/collections") @Transactional
    public CollectionView create(@AuthenticationPrincipal Actor actor, @Valid @RequestBody CollectionInput input) {
        limits.check("collection:"+actor.id(),20);
        if (new HashSet<>(input.versionIds).size()!=input.versionIds.size()) throw ApiException.bad("Duplicate versions");
        input.versionIds.forEach(benchmarks::published);
        String id=id(); db.jdbc.update("insert into collections values (?,?,?,?,?,'DRAFT',?)",id,actor.id(),input.slug,input.title,input.description,now());
        for(int i=0;i<input.versionIds.size();i++) db.jdbc.update("insert into collection_items values (?,?,?)",id,input.versionIds.get(i),i);
        audit.record(actor.id(),"COLLECTION_CREATED",id,""); return collection(id,actor);
    }
    @PostMapping("/admin/collections/{id}/publish") @Transactional
    public CollectionView publish(@AuthenticationPrincipal Actor actor, @PathVariable String id) {
        actor.requireAdmin(); var row=db.one("select * from collections where id=? for update",id);
        if (!str(row,"status").equals("DRAFT")) throw ApiException.conflict("Only draft collections may be published");
        versionIds(id).forEach(benchmarks::published);
        db.jdbc.update("update collections set status='PUBLISHED' where id=?",id); audit.record(actor.id(),"COLLECTION_PUBLISHED",id,""); return collection(id,actor);
    }
    @PostMapping("/admin/collections/{id}/withdraw") @Transactional
    public void withdraw(@AuthenticationPrincipal Actor actor, @PathVariable String id, @Valid @RequestBody BenchmarkService.Note input) {
        actor.requireAdmin(); db.one("select id from collections where id=? for update",id);
        db.jdbc.update("update collections set status='WITHDRAWN' where id=?",id); audit.record(actor.id(),"COLLECTION_WITHDRAWN",id,input.note());
    }
    @GetMapping("/collections/{id}") public CollectionView collection(@PathVariable String id, @AuthenticationPrincipal Actor actor) {
        var row=db.one("select * from collections where id=?",id);
        boolean owner=actor!=null && (actor.admin() || actor.id().equals(str(row,"owner_id")));
        if (!owner && !str(row,"status").equals("PUBLISHED")) throw ApiException.missing();
        // Withdrawn member versions disappear from public collections immediately.
        var views=new ArrayList<BenchmarkService.VersionView>();
        for(String v:versionIds(id)) try { views.add(benchmarks.detail(v,owner?actor:null)); } catch(ApiException ex) { if(ex.status.value()!=404) throw ex; }
        return new CollectionView(id,str(row,"slug"),str(row,"title"),str(row,"description"),str(row,"status"),views);
    }
    @GetMapping("/collections") public PageResult<CollectionView> collections(@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) {
        return collectionPage(null,page,size,false);
    }
    @GetMapping("/me/collections") public PageResult<CollectionView> mine(@AuthenticationPrincipal Actor actor,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) {
        return collectionPage(actor,page,size,false);
    }
    @GetMapping("/admin/collections") public PageResult<CollectionView> adminCollections(@AuthenticationPrincipal Actor actor,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) {actor.requireAdmin();return collectionPage(actor,page,size,true);}
    private PageResult<CollectionView> collectionPage(Actor actor,int page,int size,boolean all) {
        int start=offset(page,size); String where=all?"1=1":actor==null?"status='PUBLISHED'":"owner_id=?";
        Object[] filter=all || actor==null?new Object[]{}:new Object[]{actor.id()};
        long count=db.jdbc.queryForObject("select count(*) from collections where "+where,Long.class,filter);
        var args=new ArrayList<>(Arrays.asList(filter)); args.add(size); args.add(start);
        var items=db.jdbc.queryForList("select id from collections where "+where+" order by created_at desc,id limit ? offset ?",args.toArray()).stream().map(r->collection(str(r,"id"),actor)).toList();
        return new PageResult<>(items,page,size,count,(int)((count+size-1)/size));
    }
    private List<String> versionIds(String id) { return db.jdbc.queryForList("select version_id from collection_items where collection_id=? order by position",String.class,id); }
    @PostMapping("/reports") @Transactional
    public ReportView report(@AuthenticationPrincipal Actor actor,@Valid @RequestBody ReportInput input) {
        limits.check("report:"+actor.id(),20);
        if(input.targetType==Target.VERSION) benchmarks.published(input.targetId); else submissions.publicSubmission(input.targetId);
        String id=id(); db.jdbc.update("insert into content_reports(id,reporter_id,target_type,target_id,reason,status,created_at) values (?,?,?,?,?,'OPEN',?)",id,actor.id(),input.targetType.name(),input.targetId,input.reason,now());
        audit.record(actor.id(),"CONTENT_REPORTED",id,input.targetType.name()); return reportView(db.one("select * from content_reports where id=?",id));
    }
    @GetMapping("/me/reports") public PageResult<ReportView> reports(@AuthenticationPrincipal Actor actor,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) { return reportPage(actor.id(),page,size); }
    @GetMapping("/admin/reports") public PageResult<ReportView> moderation(@AuthenticationPrincipal Actor actor,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) { actor.requireAdmin(); return reportPage(null,page,size); }
    @PostMapping("/admin/reports/{id}/resolve") @Transactional
    public ReportView resolve(@AuthenticationPrincipal Actor actor,@PathVariable String id,@Valid @RequestBody ResolutionInput input) {
        actor.requireAdmin(); var row=db.one("select * from content_reports where id=? for update",id);
        if(!str(row,"status").equals("OPEN")) throw ApiException.conflict("Report already resolved");
        db.jdbc.update("update content_reports set status=?,resolution=?,resolved_by=?,resolved_at=? where id=?",input.status.name(),input.note,actor.id(),now(),id);
        audit.record(actor.id(),"REPORT_RESOLVED",id,input.note); return reportView(db.one("select * from content_reports where id=?",id));
    }
    private PageResult<ReportView> reportPage(String owner,int page,int size) {
        int start=offset(page,size); String where=owner==null?"1=1":"reporter_id=?";
        Object[] filter=owner==null?new Object[]{}:new Object[]{owner};
        long count=db.jdbc.queryForObject("select count(*) from content_reports where "+where,Long.class,filter);
        var args=new ArrayList<>(Arrays.asList(filter)); args.add(size); args.add(start);
        return new PageResult<>(db.jdbc.queryForList("select * from content_reports where "+where+" order by created_at desc,id limit ? offset ?",args.toArray()).stream().map(this::reportView).toList(),page,size,count,(int)((count+size-1)/size));
    }
    private ReportView reportView(Map<String,Object> r) { return new ReportView(str(r,"id"),str(r,"target_type"),str(r,"target_id"),str(r,"reason"),str(r,"status"),str(r,"resolution"),instant(r,"created_at"),instant(r,"resolved_at")); }
}
