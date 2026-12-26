package io.openbenchhub.auth;

import io.openbenchhub.common.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController @RequestMapping("/api/v1")
public class AccountController {
    @org.springframework.beans.factory.annotation.Autowired private OperationPolicy policy;
    private final Db db; private final PasswordEncoder passwords; private final Audit audit; private final RequestLimits limits; private final AgentAccessService agents;
    public AccountController(Db db,PasswordEncoder passwords,Audit audit,RequestLimits limits,AgentAccessService agents) { this.db=db; this.passwords=passwords; this.audit=audit; this.limits=limits; this.agents=agents; }
    public record PasswordChange(@NotNull @Size(max=1024) String currentPassword,@NotNull @Size(max=1024) String newPassword) {}
    public record ProfileInput(@NotNull @Size(max=160) String displayName) {}
    public record DisableInput(boolean disabled,@NotBlank @Size(max=2000) String note) {}
    public enum ManagedRole { USER, ADMIN }
    public record RoleInput(@NotNull ManagedRole role,@NotNull ManagedRole expectedRole,@NotBlank @Size(max=2000) String note) {}
    public record UserView(String id,String login,String role,boolean disabled,String displayName) {}
    @PutMapping("/auth/profile") @Transactional
    public Actor profile(@AuthenticationPrincipal Actor actor,@Valid @RequestBody ProfileInput input) {
        String name=AccountRules.displayName(input.displayName);db.jdbc.update("update user_accounts set display_name=? where id=?",name,actor.id());
        audit.record(actor.id(),"DISPLAY_NAME_CHANGED",actor.id(),"");return new Actor(actor.id(),actor.login(),actor.role(),name);
    }
    @PostMapping("/auth/change-password") @Transactional
    public void password(@AuthenticationPrincipal Actor actor,@Valid @RequestBody PasswordChange input) {
        limits.check("password:"+actor.id(),10);
        var user=db.one("select * from user_accounts where id=? for update",actor.id());
        if(input.currentPassword.getBytes(StandardCharsets.UTF_8).length>72 || !passwords.matches(input.currentPassword,Db.str(user,"password_hash"))) throw ApiException.forbidden();
        AccountRules.password(input.newPassword);
        db.jdbc.update("update user_accounts set password_hash=? where id=?",passwords.encode(input.newPassword),actor.id());
        db.jdbc.update("delete from auth_tokens where user_id=?",actor.id()); agents.revokeAll(actor.id()); audit.record(actor.id(),"PASSWORD_CHANGED",actor.id(),"All sessions revoked");
    }
    @PostMapping("/auth/logout-all") @Transactional
    public void logoutAll(@AuthenticationPrincipal Actor actor) { db.one("select id from user_accounts where id=? for update",actor.id()); db.jdbc.update("delete from auth_tokens where user_id=?",actor.id()); agents.revokeAll(actor.id()); }
    @GetMapping("/admin/users") public PageResult<UserView> users(@AuthenticationPrincipal Actor actor,@RequestParam(defaultValue="") String q,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) {
        actor.requireAdmin(); int start=Db.offset(page,size);
        if(q.length()>100) throw ApiException.bad("搜索内容最多 100 字符。");
        String pattern="%"+q.strip().replace("!","!!").replace("%","!%").replace("_","!_")+"%";
        String where=" where login like ? escape '!' or display_name like ? escape '!' or id like ? escape '!'";
        long count=db.jdbc.queryForObject("select count(*) from user_accounts"+where,Long.class,pattern,pattern,pattern);
        List<UserView> items=db.jdbc.query("select id,login,role,disabled,display_name from user_accounts"+where+" order by created_at desc,id limit ? offset ?",(rs,n)->new UserView(rs.getString(1),rs.getString(2),rs.getString(3),rs.getBoolean(4),rs.getString(5)),pattern,pattern,pattern,size,start);
        return new PageResult<>(items,page,size,count,(int)((count+size-1)/size));
    }
    @PostMapping("/admin/users/{id}/role") @Transactional
    public void role(@AuthenticationPrincipal Actor actor,@PathVariable String id,@Valid @RequestBody RoleInput input) {
        actor.requireSuperAdmin();
        var source=db.one("select role,disabled from user_accounts where id=? for update",actor.id());
        if(!"SUPER_ADMIN".equals(Db.str(source,"role")) || Boolean.TRUE.equals(source.get("disabled"))) throw ApiException.forbidden();
        var user=db.one("select role,disabled from user_accounts where id=? for update",id);
        String previous=Db.str(user,"role"),next=input.role.name();
        if(id.equals(actor.id()) || "SUPER_ADMIN".equals(previous)) throw ApiException.bad("超级管理员不可通过此入口更改角色。");
        if("ADMIN".equals(next) && Boolean.TRUE.equals(user.get("disabled"))) throw ApiException.bad("请先启用该账户，再任命管理员。");
        if(previous.equals(next)) return;
        if(!previous.equals(input.expectedRole.name())) throw ApiException.conflict("账户角色已变更，请刷新后重试。");
        db.jdbc.update("update user_accounts set role=? where id=?",next,id);
        db.jdbc.update("delete from auth_tokens where user_id=?",id);
        agents.revokeAll(id);
        audit.record(actor.id(),"ADMIN".equals(next)?"ADMIN_APPOINTED":"ADMIN_REVOKED",id,input.note.strip());
    }
    @PostMapping("/admin/users/{id}/disable") @Transactional
    public void disable(@AuthenticationPrincipal Actor actor,@PathVariable String id,@Valid @RequestBody DisableInput input) {
        actor.requireAdmin(); policy.active(actor); var user=db.one("select * from user_accounts where id=? for update",id);
        if(!Db.str(user,"role").equals("USER")) throw ApiException.bad("请先取消管理员身份，再禁用账户；超级管理员不能禁用。");
        db.jdbc.update("update user_accounts set disabled=?,votes_excluded=if(?,true,votes_excluded) where id=?",input.disabled,input.disabled,id);
        if(input.disabled) {
            db.jdbc.update("delete from auth_tokens where user_id=?",id); agents.revokeAll(id);
            db.jdbc.update("delete d from draft_preview_sessions d join submissions s on s.id=d.submission_id where s.owner_id=?",id);
        }
        audit.record(actor.id(),input.disabled?"USER_DISABLED":"USER_ENABLED",id,input.note);
    }
}
