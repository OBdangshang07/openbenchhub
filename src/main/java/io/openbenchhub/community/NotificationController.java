package io.openbenchhub.community;

import io.openbenchhub.auth.Actor;
import io.openbenchhub.common.*;
import java.time.Instant;
import java.util.*;
import org.springframework.context.event.EventListener;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import static io.openbenchhub.common.Db.*;

/** Notifications deliberately exclude private audit notes and hidden test material. */
@RestController @RequestMapping("/api/v1/notifications")
public class NotificationController {
    private final Db db;
    public NotificationController(Db db){this.db=db;}
    public record Notice(String id,String title,String message,String href,Instant createdAt,@io.swagger.v3.oas.annotations.media.Schema(nullable=true) Instant readAt) {}
    public record Unread(long count) {}
    @GetMapping public PageResult<Notice> list(@AuthenticationPrincipal Actor actor,@RequestParam(defaultValue="0")int page,@RequestParam(defaultValue="20")int size){int start=offset(page,size);long total=db.jdbc.queryForObject("select count(*) from notifications where user_id=?",Long.class,actor.id());return new PageResult<>(db.jdbc.queryForList("select * from notifications where user_id=? order by created_at desc,id limit ? offset ?",actor.id(),size,start).stream().map(r->new Notice(str(r,"id"),str(r,"title"),str(r,"message"),str(r,"href"),instant(r,"created_at"),instant(r,"read_at"))).toList(),page,size,total,(int)((total+size-1)/size));}
    @GetMapping("/unread-count") public Unread unread(@AuthenticationPrincipal Actor actor){return new Unread(db.jdbc.queryForObject("select count(*) from notifications where user_id=? and read_at is null",Long.class,actor.id()));}
    @PostMapping("/{id}/read") public void read(@AuthenticationPrincipal Actor actor,@PathVariable String id){db.one("select id from notifications where id=? and user_id=?",id,actor.id());db.jdbc.update("update notifications set read_at=coalesce(read_at,?) where id=? and user_id=?",now(),id,actor.id());}
    @PostMapping("/read-all") public void readAll(@AuthenticationPrincipal Actor actor){db.jdbc.update("update notifications set read_at=? where user_id=? and read_at is null",now(),actor.id());}
    private void send(String user,String title,String message,String href){if(user!=null)db.jdbc.update("insert into notifications(id,user_id,title,message,href,created_at,read_at) values (?,?,?,?,?,?,null)",id(),user,title,message,href,now());}
    @EventListener @Transactional public void changed(Audit.Recorded event){
        String action=event.action(),subject=event.subject();
        if(Set.of("VERSION_PUBLISHED","VERSION_REJECTED","VERSION_WITHDRAWN").contains(action)) {
            var rows=db.jdbc.queryForList("select b.owner_id,v.title from benchmark_versions v join benchmarks b on b.id=v.benchmark_id where v.id=?",subject);
            for(var r:rows)send(str(r,"owner_id"),action.equals("VERSION_PUBLISHED")?"基准审核通过":action.equals("VERSION_REJECTED")?"基准需要修改":"基准已下架",str(r,"title"),"/me/versions");
        }else if(Set.of("SUITE_PUBLISHED","SUITE_REJECTED").contains(action)) {
            for(var r:db.jdbc.queryForList("select o.owner_id,s.title from benchmark_suites s join suite_owners o on o.slug=s.slug where s.id=?",subject))send(str(r,"owner_id"),action.equals("SUITE_PUBLISHED")?"基准集审核通过":"基准集需要修改",str(r,"title"),"/me/suites");
        }else if(Set.of("SUBMISSION_HIDDEN","SUBMISSION_RESTORED","RUBRIC_REVIEW_RECORDED","MODEL_ASSIGNMENT_CORRECTED").contains(action)) {
            for(var r:db.jdbc.queryForList("select owner_id from submissions where id=?",subject))send(str(r,"owner_id"),action.equals("SUBMISSION_HIDDEN")?"作品已隐藏":action.equals("SUBMISSION_RESTORED")?"作品已恢复":"作品有新的处理结果","请在我的作品中查看最新状态。","/submissions/"+subject);
        }else if(action.equals("REPORT_RESOLVED")) {
            for(var r:db.jdbc.queryForList("select reporter_id from content_reports where id=?",subject))send(str(r,"reporter_id"),"举报已处理","你提交的举报有了处理结果。","/me/reports");
        }else if(Set.of("ADMIN_APPOINTED","ADMIN_REVOKED","PASSWORD_CHANGED").contains(action))send(subject,action.equals("PASSWORD_CHANGED")?"密码已修改":"账户权限已更新","请重新登录以使用最新账户状态。","/me");
    }
}
