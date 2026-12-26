package io.openbenchhub.community;

import io.openbenchhub.auth.*;
import io.openbenchhub.common.*;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Instant;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import static io.openbenchhub.common.Db.*;

@RestController @RequestMapping("/api/v1")
public class DiscussionController {
    @org.springframework.beans.factory.annotation.Autowired private io.openbenchhub.auth.OperationPolicy policy;
    private final Db db; private final Audit audit; private final RequestLimits limits;
    private final WriteReceipts receipts;
    public DiscussionController(Db db,Audit audit,RequestLimits limits,WriteReceipts receipts) {
        this.db=db;this.audit=audit;this.limits=limits;this.receipts=receipts;
    }
    public record Input(@NotBlank @Size(min=1,max=2000) String body,
        @Pattern(regexp="[0-9a-f-]{36}") @Schema(nullable=true) String versionId,
        @Pattern(regexp="[0-9a-f-]{36}") @Schema(nullable=true) String replyToId) {}
    public record Reply(String id,String authorDisplayName,
        @Schema(nullable=true) String body,boolean deleted) {}
    public record Comment(String id,String authorDisplayName,boolean benchmarkUploader,
        @Schema(nullable=true) String body,String status,Instant createdAt,
        @Schema(nullable=true) String versionNumber,@Schema(nullable=true) Reply reply,
        boolean canDelete) {}
    private Map<String,Object> benchmark(String slug,boolean lock) {
        return db.one("select b.id,b.owner_id from benchmarks b where b.slug=? and b.active=true"
            +" and exists(select 1 from benchmark_versions v where v.benchmark_id=b.id and v.status='PUBLISHED')"
            +(lock?" for update":""),slug);
    }
    private void human(Actor actor) {
        if(actor==null || actor.agentGrantId()!=null)throw ApiException.forbidden();
    }
    static String normalizeBody(String body) {
        String value=body.replace("\r\n","\n").replace('\r','\n').strip();
        if(value.isBlank() || value.length()>2000 || value.codePoints().anyMatch(c ->
            (Character.isISOControl(c) && c!='\n' && c!='\t')
            || (Character.getType(c)==Character.FORMAT && c!=0x200c && c!=0x200d)
            || Character.getType(c)==Character.SURROGATE))
            throw ApiException.bad("评论需填写 1–2000 个字符，请勿包含不可见控制字符。");
        return value;
    }
    private static final String SELECT="select c.*,u.display_name author_name,b.owner_id benchmark_owner,"
        +"v.number version_number,p.status parent_status,p.body parent_body,pu.display_name parent_author"
        +" from benchmark_comments c join user_accounts u on u.id=c.author_id"
        +" join benchmarks b on b.id=c.benchmark_id left join benchmark_versions v on v.id=c.version_id"
        +" left join benchmark_comments p on p.id=c.reply_to_id"
        +" left join user_accounts pu on pu.id=p.author_id";
    private String name(Map<String,Object> row,String column) {
        String value=str(row,column);return value==null||value.isBlank()?"用户":value;
    }
    private Comment view(Map<String,Object> row,Actor actor) {
        boolean deleted="DELETED".equals(str(row,"status"));
        String parent=str(row,"reply_to_id");Reply reply=null;
        if(parent!=null) {
            boolean parentDeleted="DELETED".equals(str(row,"parent_status"));
            String text=parentDeleted?null:str(row,"parent_body");
            if(text!=null&&text.codePointCount(0,text.length())>160)text=text.substring(0,text.offsetByCodePoints(0,160))+"…";
            reply=new Reply(parent,name(row,"parent_author"),text,parentDeleted);
        }
        boolean canDelete=!deleted&&actor!=null&&actor.agentGrantId()==null
            &&(actor.admin()||actor.id().equals(str(row,"author_id")));
        return new Comment(str(row,"id"),name(row,"author_name"),
            Objects.equals(row.get("author_id"),row.get("benchmark_owner")),
            deleted?null:str(row,"body"),str(row,"status"),instant(row,"created_at"),
            str(row,"version_number"),reply,canDelete);
    }
    @GetMapping("/benchmarks/{slug}/discussions")
    @Operation(operationId="listBenchmarkDiscussions")
    @Transactional(readOnly=true)
    public PageResult<Comment> list(@AuthenticationPrincipal Actor actor,@PathVariable String slug,
        @RequestParam(defaultValue="0")int page,@RequestParam(defaultValue="20")int size,HttpServletResponse response) {
        // Permission flags depend on the current viewer; deletion must also become visible immediately.
        response.setHeader("Cache-Control","no-store");
        int start=offset(page,size);String id=str(benchmark(slug,false),"id");
        long total=db.jdbc.queryForObject("select count(*) from benchmark_comments where benchmark_id=?",Long.class,id);
        var items=db.jdbc.queryForList(SELECT+" where c.benchmark_id=? order by c.created_at desc,c.id desc limit ? offset ?",id,size,start)
            .stream().map(row->view(row,actor)).toList();
        return new PageResult<>(items,page,size,total,(int)((total+size-1)/size));
    }
    @PostMapping("/benchmarks/{slug}/discussions") @ResponseStatus(HttpStatus.CREATED)
    @Operation(operationId="postBenchmarkDiscussion")
    @Transactional
    public Comment create(@AuthenticationPrincipal Actor actor,@PathVariable String slug,
        @RequestHeader("Idempotency-Key")String key,@Valid @RequestBody Input input) {
        human(actor);String body=normalizeBody(input.body());var benchmark=benchmark(slug,true);
        String bid=str(benchmark,"id");String operation="benchmark-discussion:"+bid;
        Input normalized=new Input(body,input.versionId(),input.replyToId());
        String existing=receipts.reserve(actor,operation,key,normalized);
        if(existing!=null)return view(db.one(SELECT+" where c.id=? and c.benchmark_id=?",existing,bid),actor);
        limits.check("discussion-post:"+actor.id(),20);
        policy.consume(actor,io.openbenchhub.auth.OperationPolicy.Operation.COMMENT,1);
        if(input.versionId()!=null)db.one("select id from benchmark_versions where id=? and benchmark_id=? and status='PUBLISHED' for update",input.versionId(),bid);
        if(input.replyToId()!=null)db.one("select id from benchmark_comments where id=? and benchmark_id=? and status='VISIBLE' for update",input.replyToId(),bid);
        String id=id();db.jdbc.update("insert into benchmark_comments(id,benchmark_id,author_id,version_id,reply_to_id,body,status,created_at) values(?,?,?,?,?,?,'VISIBLE',?)",
            id,bid,actor.id(),input.versionId(),input.replyToId(),body,now());
        receipts.complete(actor,operation,key,id);audit.record(actor.id(),"DISCUSSION_POSTED",id,"Benchmark: "+bid);
        return view(db.one(SELECT+" where c.id=?",id),actor);
    }
    @DeleteMapping("/discussions/{id}") @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(operationId="deleteBenchmarkDiscussion")
    @Transactional
    public void delete(@AuthenticationPrincipal Actor actor,@PathVariable String id) {
        human(actor);var row=db.one("select * from benchmark_comments where id=? for update",id);
        actor.requireOwner(str(row,"author_id"));
        if("DELETED".equals(str(row,"status")))return;
        limits.check("discussion-delete:"+actor.id(),60);
        db.jdbc.update("update benchmark_comments set status='DELETED',deleted_at=?,deleted_by=? where id=?",now(),actor.id(),id);
        audit.record(actor.id(),"DISCUSSION_DELETED",id,actor.id().equals(str(row,"author_id"))?"Deleted by author":"Removed by administrator");
    }
}
