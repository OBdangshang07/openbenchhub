package io.openbenchhub.auth;

import io.openbenchhub.common.*;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Recent password confirmation is tied to one authenticated session, never the account globally. */
@Service
public class AdministrativeAccess {
    private final Db db;private final PasswordEncoder passwords;private final RequestLimits limits;private final Audit audit;private final boolean required,secure;
    public AdministrativeAccess(Db db,PasswordEncoder passwords,RequestLimits limits,Audit audit,@Value("${app.security.admin-step-up-required:false}")boolean required,@Value("${app.public-base-url}")String base){this.db=db;this.passwords=passwords;this.limits=limits;this.audit=audit;this.required=required;this.secure=base.startsWith("https://");}
    private String token(HttpServletRequest req){String header=req.getHeader("Authorization");return header!=null&&header.startsWith("Bearer ")?header.substring(7):BrowserAuthController.cookie(req,secure);}
    public void require(Actor actor,HttpServletRequest req){
        if(!required)return;actor.requireAdmin();
        String raw=token(req);
        if(actor.agentGrantId()!=null||raw==null||!db.jdbc.queryForObject("select exists(select 1 from admin_stepups s join auth_tokens t on t.token_hash=s.token_hash and t.user_id=s.user_id join user_accounts u on u.id=s.user_id where s.token_hash=? and s.user_id=? and s.expires_at>UTC_TIMESTAMP(6) and t.expires_at>UTC_TIMESTAMP(6) and u.disabled=false and u.role=?)",Boolean.class,Json.hash(raw),actor.id(),actor.role()))throw new ApiException(org.springframework.http.HttpStatus.FORBIDDEN,"ADMIN_REAUTH_REQUIRED","为保护管理操作，请再次验证当前密码。");
    }
    @Transactional public Instant confirm(Actor actor,HttpServletRequest req,String password){
        actor.requireAdmin();if(actor.agentGrantId()!=null)throw ApiException.forbidden();
        limits.check("admin-stepup:"+actor.id(),5);
        var user=db.one("select password_hash,role,disabled from user_accounts where id=? for update",actor.id());
        if(Boolean.TRUE.equals(user.get("disabled"))||!actor.role().equals(Db.str(user,"role"))||password.getBytes(StandardCharsets.UTF_8).length>72||!passwords.matches(password,Db.str(user,"password_hash")))throw ApiException.forbidden();
        String raw=token(req);if(raw==null)throw ApiException.forbidden();
        Instant expires=Instant.now().plusSeconds(600);
        db.jdbc.update("insert into admin_stepups values (?,?,?) on duplicate key update expires_at=values(expires_at)",Json.hash(raw),actor.id(),java.sql.Timestamp.from(expires));
        audit.record(actor.id(),"ADMIN_REAUTHENTICATED",actor.id(),"Session scoped; valid 10 minutes");return expires;
    }
    @Scheduled(fixedDelay=600000)public void cleanup(){db.jdbc.update("delete from admin_stepups where expires_at<UTC_TIMESTAMP(6) limit 5000");}
}
