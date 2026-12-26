package io.openbenchhub.auth;

import io.openbenchhub.common.*;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.Instant;
import java.util.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import static io.openbenchhub.common.Db.*;

@RestController @RequestMapping("/api/v1")
public class SecurityAdministration {
    private final Db db;private final Audit audit;private final AgentAccessService agents;private final OperationPolicy policy;private final AdministrativeAccess access;
    public SecurityAdministration(Db db,Audit audit,AgentAccessService agents,OperationPolicy policy,AdministrativeAccess access){this.db=db;this.audit=audit;this.agents=agents;this.policy=policy;this.access=access;}
    public record Confirmation(@NotNull @Size(max=1024)String currentPassword){}
    public record Confirmed(Instant expiresAt){}
    @PostMapping("/auth/admin/step-up") public Confirmed confirm(@AuthenticationPrincipal Actor actor,HttpServletRequest request,@Valid @RequestBody Confirmation input){return new Confirmed(access.confirm(actor,request,input.currentPassword));}
    @GetMapping("/me/security-limits") public OperationPolicy.Status limits(@AuthenticationPrincipal Actor actor){return policy.status(actor);}
    public record Account(String id,String login,String displayName,String role,boolean disabled,String trustLevel,boolean votesExcluded,Instant createdAt,
        @io.swagger.v3.oas.annotations.media.Schema(nullable=true)String registrationIp,long submissions,long votes){}
    @GetMapping("/admin/security/accounts")
    public PageResult<Account> accounts(@AuthenticationPrincipal Actor actor,@RequestParam(defaultValue="")String q,@RequestParam(defaultValue="0")int page,@RequestParam(defaultValue="20")int size){
        actor.requireAdmin();int offset=offset(page,size);if(q.length()>100)throw ApiException.bad("搜索条件过长。");
        String like="%"+q.strip().replace("!","!!").replace("%","!%").replace("_","!_")+"%";
        String where=" where (u.login like ? escape '!' or u.display_name like ? escape '!' or r.source_ip=?)";
        String from=" from user_accounts u left join registration_sources r on r.user_id=u.id";
        long count=db.jdbc.queryForObject("select count(*)"+from+where,Long.class,like,like,q.strip());
        var rows=db.jdbc.queryForList("select u.*,r.source_ip,(select count(*) from submissions s where s.owner_id=u.id) submissions,(select count(*) from blind_pairs p where p.user_id=u.id and p.choice is not null) votes"+from+where+" order by u.created_at desc,u.id limit ? offset ?",like,like,q.strip(),size,offset);
        return new PageResult<>(rows.stream().map(r->new Account(str(r,"id"),str(r,"login"),str(r,"display_name"),str(r,"role"),Boolean.TRUE.equals(r.get("disabled")),str(r,"trust_level"),Boolean.TRUE.equals(r.get("votes_excluded")),instant(r,"created_at"),str(r,"source_ip"),((Number)r.get("submissions")).longValue(),((Number)r.get("votes")).longValue())).toList(),page,size,count,(int)((count+size-1)/size));
    }
    public enum Action { SUSPEND, ENABLE, EXCLUDE_VOTES, RESTORE_VOTES, TRUST, RESTRICT, QUARANTINE }
    public record ActionInput(@NotEmpty @Size(max=50)List<@Pattern(regexp="[0-9a-f-]{36}")String> accountIds,@NotNull Action action,@NotBlank @Size(max=2000)String note){}
    public record ActionResult(int affected,String action){}
    @PostMapping("/admin/security/actions") @Transactional
    public ActionResult action(@AuthenticationPrincipal Actor actor,@Valid @RequestBody ActionInput input){
        actor.requireAdmin();policy.active(actor);
        var ids=new TreeSet<>(input.accountIds);if(ids.size()!=input.accountIds.size())throw ApiException.bad("账户列表不能重复。");
        var users=new ArrayList<Map<String,Object>>();
        for(String id:ids){var user=db.one("select id,role,disabled,trust_level,votes_excluded from user_accounts where id=? for update",id);if(!"USER".equals(str(user,"role"))||id.equals(actor.id()))throw ApiException.bad("批量安全操作仅适用于普通账户。");users.add(user);}
        for(var user:users){String id=str(user,"id");
            switch(input.action){
                case SUSPEND,QUARANTINE -> {db.jdbc.update("update user_accounts set disabled=true,votes_excluded=true where id=?",id);revoke(id);}
                case ENABLE -> db.jdbc.update("update user_accounts set disabled=false where id=?",id);
                case EXCLUDE_VOTES -> db.jdbc.update("update user_accounts set votes_excluded=true where id=?",id);
                case RESTORE_VOTES -> db.jdbc.update("update user_accounts set votes_excluded=false where id=?",id);
                case TRUST -> db.jdbc.update("update user_accounts set trust_level='TRUSTED' where id=?",id);
                case RESTRICT -> db.jdbc.update("update user_accounts set trust_level='NEW' where id=?",id);
            }
            if(input.action==Action.QUARANTINE){
                for(String sid:db.jdbc.queryForList("select id from submissions where owner_id=? and status in ('SEALED','OWNER_HIDDEN') order by id for update",String.class,id)){
                    db.jdbc.update("update submissions set status='HIDDEN' where id=?",sid);audit.record(actor.id(),"SUBMISSION_HIDDEN",sid,input.note.strip());}
                for(String vid:db.jdbc.queryForList("select v.id from benchmark_versions v join benchmarks b on b.id=v.benchmark_id where b.owner_id=? and v.status='IN_REVIEW' order by v.id for update",String.class,id)){
                    db.jdbc.update("update benchmark_versions set status='REJECTED',review_note=? where id=?",input.note.strip(),vid);audit.record(actor.id(),"VERSION_REJECTED",vid,input.note.strip());}
            }
            audit.record(actor.id(),"SECURITY_"+input.action.name(),id,"Before disabled="+user.get("disabled")+", trust="+user.get("trust_level")+", votesExcluded="+user.get("votes_excluded")+"; "+input.note.strip());
        }
        return new ActionResult(users.size(),input.action.name());
    }
    private void revoke(String id){db.jdbc.update("delete from auth_tokens where user_id=?",id);db.jdbc.update("delete from admin_stepups where user_id=?",id);agents.revokeAll(id);db.jdbc.update("delete d from draft_preview_sessions d join submissions s on s.id=d.submission_id where s.owner_id=?",id);}
}
