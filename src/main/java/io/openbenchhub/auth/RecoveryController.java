package io.openbenchhub.auth;

import io.openbenchhub.common.*;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import static io.openbenchhub.common.Db.*;

@RestController @RequestMapping("/api/v1/auth")
public class RecoveryController {
    private final Db db;private final RecoveryMail mail;private final PasswordEncoder passwords;private final RequestLimits limits;private final AgentAccessService agents;private final Audit audit;private final String frontend;
    public RecoveryController(Db db,RecoveryMail mail,PasswordEncoder passwords,RequestLimits limits,AgentAccessService agents,Audit audit,@Value("${app.frontend-base-url}")String frontend){this.db=db;this.mail=mail;this.passwords=passwords;this.limits=limits;this.agents=agents;this.audit=audit;this.frontend=frontend;}
    public record Capabilities(boolean enabled) {}
    public record EmailView(@io.swagger.v3.oas.annotations.media.Schema(nullable=true)String email) {}
    public record BindInput(@NotBlank @Email @Size(max=254)String email,@NotNull @Size(max=1024)String currentPassword) {}
    public record PasswordInput(@NotNull @Size(max=1024)String currentPassword) {}
    public record TokenInput(@NotBlank @Size(max=100)String token) {}
    public record ResetInput(@NotBlank @Size(max=100)String token,@NotNull @Size(max=1024)String newPassword) {}
    public record RequestInput(@NotBlank @Size(max=64)String login) {}
    @GetMapping("/recovery/capabilities")public Capabilities capabilities(){return new Capabilities(mail.enabled());}
    @GetMapping("/email")public EmailView email(@AuthenticationPrincipal Actor actor){return new EmailView(str(db.one("select email from user_accounts where id=?",actor.id()),"email"));}
    private void checkPassword(Map<String,Object> user,String raw){if(raw.getBytes(StandardCharsets.UTF_8).length>72||!passwords.matches(raw,str(user,"password_hash")))throw ApiException.forbidden();}
    private void issue(Map<String,Object> user,String email,String purpose){
        byte[] bytes=new byte[32];new SecureRandom().nextBytes(bytes);String raw=Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);Instant expiry=Instant.now().plusSeconds(3600);
        db.jdbc.update("delete from email_tokens where user_id=? and purpose=?",user.get("id"),purpose);
        db.jdbc.update("insert into email_tokens values (?,?,?,?,?,?)",Json.hash(raw),user.get("id"),purpose,email,Json.hash(str(user,"password_hash")),java.sql.Timestamp.from(expiry));
        String path=purpose.equals("BIND")?"/account/email-confirm":"/reset-password";
        mail.enqueue(email,purpose.equals("BIND")?"OpenBenchHub 验证邮箱":"OpenBenchHub 重置密码","请在1小时内打开以下链接：\n"+frontend+path+"#token="+raw+"\n如果不是你发起的请求，请忽略此邮件。",expiry);
    }
    @PostMapping("/email/bind") @Transactional public void bind(@AuthenticationPrincipal Actor actor,@Valid @RequestBody BindInput input){limits.check("email-bind:"+actor.id(),5);var user=db.one("select * from user_accounts where id=? for update",actor.id());checkPassword(user,input.currentPassword);String email=input.email.strip().toLowerCase(Locale.ROOT);if(email.codePoints().anyMatch(c->c<33||c>126))throw ApiException.bad("请使用标准邮箱地址。");issue(user,email,"BIND");}
    private Map<String,Object> consume(String raw,String purpose,String owner){
        var candidates=db.jdbc.queryForList("select user_id from email_tokens where token_hash=?",Json.hash(raw));if(candidates.isEmpty())throw ApiException.bad("链接无效或已过期，请重新申请。");
        String id=str(candidates.getFirst(),"user_id");var user=db.one("select * from user_accounts where id=? for update",id);
        var rows=db.jdbc.queryForList("select * from email_tokens where token_hash=? for update",Json.hash(raw));
        if(rows.isEmpty())throw ApiException.bad("链接无效或已过期，请重新申请。");var token=rows.getFirst();
        if(Boolean.TRUE.equals(user.get("disabled"))||!purpose.equals(str(token,"purpose"))||owner!=null&&!owner.equals(id)||!instant(token,"expires_at").isAfter(Instant.now())||!Json.hash(str(user,"password_hash")).equals(str(token,"password_stamp"))||purpose.equals("RESET")&&!Objects.equals(user.get("email"),token.get("email")))throw ApiException.bad("链接无效或已过期，请重新申请。");
        db.jdbc.update("delete from email_tokens where user_id=?",id);return token;
    }
    @PostMapping("/email/confirm") @Transactional public void confirm(@AuthenticationPrincipal Actor actor,@Valid @RequestBody TokenInput input){limits.check("email-confirm:"+actor.id(),10);var token=consume(input.token,"BIND",actor.id());try{db.jdbc.update("update user_accounts set email=? where id=?",token.get("email"),actor.id());}catch(org.springframework.dao.DuplicateKeyException ex){throw ApiException.conflict("此邮箱不能绑定，请使用其他邮箱。");}audit.record(actor.id(),"EMAIL_BOUND",actor.id(),"");}
    @DeleteMapping("/email") @Transactional public void remove(@AuthenticationPrincipal Actor actor,@Valid @RequestBody PasswordInput input){limits.check("email-bind:"+actor.id(),5);var user=db.one("select * from user_accounts where id=? for update",actor.id());checkPassword(user,input.currentPassword);db.jdbc.update("update user_accounts set email=null where id=?",actor.id());db.jdbc.update("delete from email_tokens where user_id=?",actor.id());audit.record(actor.id(),"EMAIL_REMOVED",actor.id(),"");}
    @PostMapping("/recovery/request") @Transactional public void request(@Valid @RequestBody RequestInput input,HttpServletRequest req){limits.check("recovery-ip:"+req.getRemoteAddr(),10);String login=input.login.strip().toLowerCase(Locale.ROOT);limits.check("recovery-user:"+Json.hash(login),3);if(!mail.enabled())return;var users=db.jdbc.queryForList("select * from user_accounts where login=? and disabled=false and email is not null for update",login);mail.checkCapacity();if(!users.isEmpty())issue(users.getFirst(),str(users.getFirst(),"email"),"RESET");}
    @PostMapping("/recovery/reset") @Transactional public void reset(@Valid @RequestBody ResetInput input,HttpServletRequest req){limits.check("recovery-reset:"+req.getRemoteAddr(),20);AccountRules.password(input.newPassword);var token=consume(input.token,"RESET",null);String id=str(token,"user_id");db.jdbc.update("update user_accounts set password_hash=? where id=?",passwords.encode(input.newPassword),id);db.jdbc.update("delete from auth_tokens where user_id=?",id);agents.revokeAll(id);audit.record(id,"PASSWORD_CHANGED",id,"Password recovery; all sessions revoked");}
}
