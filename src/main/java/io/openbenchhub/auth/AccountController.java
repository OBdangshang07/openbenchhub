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
    private final Db db; private final PasswordEncoder passwords; private final Audit audit; private final RequestLimits limits;
    public AccountController(Db db,PasswordEncoder passwords,Audit audit,RequestLimits limits) { this.db=db; this.passwords=passwords; this.audit=audit; this.limits=limits; }
    public record PasswordChange(@NotBlank @Size(max=72) String currentPassword,@NotBlank @Size(min=12,max=72) String newPassword) {}
    public record DisableInput(boolean disabled,@NotBlank @Size(max=2000) String note) {}
    public record UserView(String id,String login,String role,boolean disabled) {}
    @PostMapping("/auth/change-password") @Transactional
    public void password(@AuthenticationPrincipal Actor actor,@Valid @RequestBody PasswordChange input) {
        limits.check("password:"+actor.id(),10);
        var user=db.one("select * from user_accounts where id=? for update",actor.id());
        if(!passwords.matches(input.currentPassword,Db.str(user,"password_hash"))) throw ApiException.forbidden();
        int bytes=input.newPassword.getBytes(StandardCharsets.UTF_8).length;
        if(bytes<12 || bytes>72) throw ApiException.bad("Password must contain 12 to 72 UTF-8 bytes");
        db.jdbc.update("update user_accounts set password_hash=? where id=?",passwords.encode(input.newPassword),actor.id());
        db.jdbc.update("delete from auth_tokens where user_id=?",actor.id()); audit.record(actor.id(),"PASSWORD_CHANGED",actor.id(),"All sessions revoked");
    }
    @PostMapping("/auth/logout-all") @Transactional
    public void logoutAll(@AuthenticationPrincipal Actor actor) { db.jdbc.update("delete from auth_tokens where user_id=?",actor.id()); }
    @GetMapping("/admin/users") public PageResult<UserView> users(@AuthenticationPrincipal Actor actor,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) {
        actor.requireAdmin(); int start=Db.offset(page,size); long count=db.jdbc.queryForObject("select count(*) from user_accounts",Long.class);
        List<UserView> items=db.jdbc.query("select id,login,role,disabled from user_accounts order by created_at desc,id limit ? offset ?",(rs,n)->new UserView(rs.getString(1),rs.getString(2),rs.getString(3),rs.getBoolean(4)),size,start);
        return new PageResult<>(items,page,size,count,(int)((count+size-1)/size));
    }
    @PostMapping("/admin/users/{id}/disable") @Transactional
    public void disable(@AuthenticationPrincipal Actor actor,@PathVariable String id,@Valid @RequestBody DisableInput input) {
        actor.requireAdmin(); var user=db.one("select * from user_accounts where id=? for update",id);
        if(Db.str(user,"role").equals("ADMIN")) throw ApiException.bad("Administrator accounts cannot be disabled through this endpoint");
        db.jdbc.update("update user_accounts set disabled=? where id=?",input.disabled,id);
        if(input.disabled) db.jdbc.update("delete from auth_tokens where user_id=?",id);
        audit.record(actor.id(),input.disabled?"USER_DISABLED":"USER_ENABLED",id,input.note);
    }
}
