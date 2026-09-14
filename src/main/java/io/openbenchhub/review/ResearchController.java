package io.openbenchhub.review;

import io.openbenchhub.auth.Actor;
import io.openbenchhub.benchmark.*;
import io.openbenchhub.common.*;
import io.openbenchhub.submission.SubmissionService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.net.URI;
import java.time.Instant;
import java.sql.Timestamp;
import java.util.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import static io.openbenchhub.common.Db.*;

@RestController @RequestMapping("/api/v1")
public class ResearchController {
    private final Db db; private final Json json; private final SubmissionService submissions; private final BenchmarkService benchmarks; private final Audit audit;
    public ResearchController(Db db,Json json,SubmissionService submissions,BenchmarkService benchmarks,Audit audit) {this.db=db;this.json=json;this.submissions=submissions;this.benchmarks=benchmarks;this.audit=audit;}
    public enum Track { FIXED_MATERIAL, LIVE_WEB }
    public record Source(@NotBlank @Pattern(regexp="[a-z][a-z0-9_]{0,39}") String id,@NotBlank @Size(max=300) String title,
        @Size(max=2000) String url,@Size(max=36) String resourceId,Instant accessedAt,@NotBlank @Size(max=6000) String quotation) {}
    public record Claim(@NotBlank @Pattern(regexp="[a-z][a-z0-9_]{0,39}") String id,@NotBlank @Size(max=4000) String statement,
        @NotEmpty @Size(max=20) List<@NotBlank String> sourceIds,@NotBlank @Size(max=2000) String reasoning) {}
    public record EvidenceInput(@NotNull Track track,@NotEmpty @Size(max=100) List<@Valid Source> sources,@NotEmpty @Size(max=100) List<@Valid Claim> claims) {}
    public record EvidenceView(String id,String submissionId,Track track,List<Source> sources,List<Claim> claims,String contentHash,Instant createdAt,List<CitationView> checks) {}
    public enum Verdict { SUPPORTED, CONTRADICTED, UNVERIFIABLE, SOURCE_UNAVAILABLE }
    public record CitationInput(@NotBlank @Size(max=40) String sourceId,@NotNull Verdict verdict,@NotBlank @Size(max=4000) String evidence,@Size(max=36) String supersedesId) {}
    public record CitationView(String id,String sourceId,String reviewerId,String verdict,String evidence,@io.swagger.v3.oas.annotations.media.Schema(nullable=true) String supersedesId,boolean current,Instant createdAt) {}
    public record AssignmentInput(@NotBlank @Size(max=36) String submissionId,@NotBlank @Size(max=36) String reviewerId,@NotNull Instant dueAt) {}
    public record AssignmentView(String id,String submissionId,String reviewerId,String status,Instant dueAt) {}
    @PostMapping("/submissions/{id}/evidence") @Transactional
    public EvidenceView create(@AuthenticationPrincipal Actor actor,@PathVariable String id,@Valid @RequestBody EvidenceInput input) {
        var s=submissions.publicSubmission(id);actor.requireOwner(s.ownerId);var spec=benchmarks.spec(benchmarks.published(s.versionId));
        if(spec.category()!=BenchmarkSpec.Category.RESEARCH) throw ApiException.bad("Evidence workspace requires a research benchmark");
        if((input.track==Track.LIVE_WEB)!=spec.permissions().network()) throw ApiException.bad("Research track must match the published network rule");
        Set<String> ids=new HashSet<>();
        for(var source:input.sources) {
            if(!ids.add(source.id)) throw ApiException.bad("Duplicate source IDs");
            if(input.track==Track.FIXED_MATERIAL) {
                if(source.resourceId==null || !spec.resourceIds().contains(source.resourceId) || source.url!=null) throw ApiException.bad("Fixed-material sources must reference frozen benchmark resources");
            } else {
                safeUrl(source.url);
                if(source.resourceId!=null || source.accessedAt==null || source.accessedAt.isAfter(Instant.now().plusSeconds(300))) throw ApiException.bad("Web citations need an access time and URL");
            }
        }
        if(new HashSet<>(input.claims.stream().map(Claim::id).toList()).size()!=input.claims.size()) throw ApiException.bad("Duplicate claim IDs");
        for(var claim:input.claims) if(!ids.containsAll(claim.sourceIds) || new HashSet<>(claim.sourceIds).size()!=claim.sourceIds.size()) throw ApiException.bad("Claims must reference existing distinct sources");
        if(json.write(input).length()>500000) throw ApiException.bad("Evidence exceeds 500 KB");
        String evidenceId=id();String hash=Json.hash(json.canonical(Map.of("submissionHash",s.contentHash,"evidence",input)));
        db.jdbc.update("insert into research_evidence values (?,?,?,?,?,?,?,?)",evidenceId,id,actor.id(),input.track.name(),json.write(input.claims),json.write(input.sources),hash,now());
        audit.record(actor.id(),"RESEARCH_EVIDENCE_SEALED",id,hash);return evidence(id,actor);
    }
    @GetMapping("/submissions/{id}/evidence") public EvidenceView evidence(@PathVariable String id,@AuthenticationPrincipal Actor actor) {
        submissions.readable(id,actor);var r=db.one("select * from research_evidence where submission_id=?",id);
        var claims=Arrays.asList(json.read(str(r,"claims_json"),Claim[].class));var sources=Arrays.asList(json.read(str(r,"sources_json"),Source[].class));
        var checks=db.jdbc.queryForList("select c.*, not exists(select 1 from citation_checks newer where newer.supersedes_id=c.id) as is_current from citation_checks c where evidence_id=? order by created_at,id",str(r,"id")).stream().map(this::citationView).toList();
        return new EvidenceView(str(r,"id"),id,Track.valueOf(str(r,"track")),sources,claims,str(r,"content_hash"),instant(r,"created_at"),checks);
    }
    @PostMapping("/submissions/{id}/citation-checks") @Transactional
    public CitationView check(@AuthenticationPrincipal Actor actor,@PathVariable String id,@Valid @RequestBody CitationInput input) {
        var s=submissions.publicSubmission(id);authorizeReviewer(db,actor,id,s.ownerId);var e=evidence(id,actor);
        if(e.sources.stream().noneMatch(source->source.id.equals(input.sourceId))) throw ApiException.bad("Unknown source ID");
        if(input.supersedesId!=null) {
            var old=db.one("select * from citation_checks where id=? for update",input.supersedesId);
            if(!str(old,"evidence_id").equals(e.id) || !str(old,"source_id").equals(input.sourceId) || !str(old,"reviewer_id").equals(actor.id())) throw ApiException.forbidden();
        } else if(db.jdbc.queryForObject("select count(*) from citation_checks where evidence_id=? and source_id=? and reviewer_id=?",Integer.class,e.id,input.sourceId,actor.id())>0) throw ApiException.conflict("Use supersedesId to correct a previous citation check");
        String check=id();db.jdbc.update("insert into citation_checks values (?,?,?,?,?,?,?,?)",check,e.id,input.sourceId,actor.id(),input.verdict.name(),input.evidence,input.supersedesId,now());
        audit.record(actor.id(),"CITATION_CHECK_RECORDED",id,check);
        var row=db.one("select *,1 as is_current from citation_checks where id=?",check);return citationView(row);
    }
    private CitationView citationView(Map<String,Object> r) {return new CitationView(str(r,"id"),str(r,"source_id"),str(r,"reviewer_id"),str(r,"verdict"),str(r,"evidence"),str(r,"supersedes_id"),((Number)r.get("is_current")).intValue()==1,instant(r,"created_at"));}
    @PostMapping("/admin/review-assignments") @Transactional
    public AssignmentView assign(@AuthenticationPrincipal Actor actor,@Valid @RequestBody AssignmentInput input) {
        actor.requireAdmin();var s=submissions.publicSubmission(input.submissionId);
        if(s.ownerId.equals(input.reviewerId)) throw ApiException.bad("Authors cannot review their own artifacts");
        db.one("select id from user_accounts where id=? and disabled=false",input.reviewerId);
        if(input.dueAt.isBefore(Instant.now()) || input.dueAt.isAfter(Instant.now().plusSeconds(90L*86400))) throw ApiException.bad("Due date must be within the next 90 days");
        String id=id();db.jdbc.update("insert into review_assignments values (?,?,?,?,'ASSIGNED',?,?)",id,input.submissionId,input.reviewerId,actor.id(),Timestamp.from(input.dueAt),now());
        audit.record(actor.id(),"REVIEW_ASSIGNED",input.submissionId,input.reviewerId);return new AssignmentView(id,input.submissionId,input.reviewerId,"ASSIGNED",input.dueAt);
    }
    @GetMapping("/me/review-assignments") public PageResult<AssignmentView> assignments(@AuthenticationPrincipal Actor actor,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) {
        int start=offset(page,size);long count=db.jdbc.queryForObject("select count(*) from review_assignments where reviewer_id=?",Long.class,actor.id());
        var items=db.jdbc.queryForList("select * from review_assignments where reviewer_id=? order by due_at,id limit ? offset ?",actor.id(),size,start).stream().map(r->new AssignmentView(str(r,"id"),str(r,"submission_id"),str(r,"reviewer_id"),str(r,"status"),instant(r,"due_at"))).toList();
        return new PageResult<>(items,page,size,count,(int)((count+size-1)/size));
    }
    @PostMapping("/admin/review-assignments/{id}/cancel") @Transactional public void cancel(@AuthenticationPrincipal Actor actor,@PathVariable String id) {actor.requireAdmin();db.one("select id from review_assignments where id=? for update",id);db.jdbc.update("update review_assignments set status='CANCELLED' where id=?",id);audit.record(actor.id(),"REVIEW_ASSIGNMENT_CANCELLED",id,"");}
    public static void authorizeReviewer(Db db,Actor actor,String submission,String owner) {
        if(actor.id().equals(owner)) throw ApiException.forbidden();
        if(!actor.admin() && db.jdbc.queryForObject("select count(*) from review_assignments where submission_id=? and reviewer_id=? and status in ('ASSIGNED','COMPLETED')",Integer.class,submission,actor.id())==0) throw ApiException.forbidden();
    }
    private void safeUrl(String value) {
        try {var u=URI.create(value);if(!Set.of("https","http").contains(u.getScheme()) || u.getHost()==null || u.getUserInfo()!=null) throw new IllegalArgumentException();}catch(Exception ex){throw ApiException.bad("Source needs an HTTP(S) URL without credentials");}
        // URLs are evidence labels. The API never fetches arbitrary citation URLs.
    }
}
