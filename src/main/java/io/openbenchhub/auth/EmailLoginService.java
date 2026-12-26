package io.openbenchhub.auth;

import io.openbenchhub.common.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.Instant;
import java.util.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static io.openbenchhub.common.Db.*;

/** Only verified existing mailboxes can sign in; raw codes and unknown mailboxes are not stored. */
@Service public class EmailLoginService {
    private final Db db;private final RecoveryMail mail;private final AuthService auth;private final RequestLimits limits;private final Audit audit;
    private final boolean enabled;private final byte[] key;private final SecureRandom random=new SecureRandom();
    public EmailLoginService(Db db,RecoveryMail mail,AuthService auth,RequestLimits limits,Audit audit,
            @Value("${app.mail.login-enabled:false}")boolean enabled,@Value("${app.mail.login-code-key:}")String key){
        this.db=db;this.mail=mail;this.auth=auth;this.limits=limits;this.audit=audit;this.enabled=enabled;
        this.key=key.isBlank()?new byte[0]:Base64.getDecoder().decode(key);
        if(enabled&&(!mail.enabled()||this.key.length!=32))throw new IllegalStateException("Email login requires mail and an independent 32-byte code key");
    }
    public record Capability(boolean enabled,int expiresInSeconds,int resendAfterSeconds){}
    public record Requested(int resendAfterSeconds){}
    public Capability capability(){return new Capability(enabled&&mail.enabled(),300,60);}
    private void requireEnabled(){if(!capability().enabled())throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE,"EMAIL_LOGIN_UNAVAILABLE","邮箱验证码登录暂时不可用，请使用账号密码登录。");}
    private String normalize(String value){String email=value.strip().toLowerCase(Locale.ROOT);if(email.length()>254||email.codePoints().anyMatch(c->c<33||c>126)||!email.matches("[^@]+@[^@]+\\.[^@]+"))throw ApiException.bad("请填写有效的邮箱地址。");return email;}
    private String sign(String value){try{Mac mac=Mac.getInstance("HmacSHA256");mac.init(new SecretKeySpec(key,"HmacSHA256"));return HexFormat.of().formatHex(mac.doFinal(value.getBytes(StandardCharsets.UTF_8)));}catch(GeneralSecurityException ex){throw new IllegalStateException("Email code signing unavailable");}}
    @Transactional public Requested request(String rawEmail,String ip){
        requireEnabled();String email=normalize(rawEmail),hash=sign("email:"+email);
        limits.check("email-code-send-ip:"+ip,10);limits.check("email-code-send-email:"+hash,3);limits.check("email-code-send-global",50);limits.checkDaily("email-code-send:"+hash,10);
        var users=db.jdbc.queryForList("select id,password_hash,disabled from user_accounts where email=? for update",email);
        String nonce=UUID.randomUUID().toString(),code=String.format(Locale.ROOT,"%06d",random.nextInt(1000000));Instant expiry=Instant.now().plusSeconds(300);
        db.jdbc.update("insert ignore into email_login_codes(email_hash,user_id,nonce,code_hash,password_stamp,expires_at,next_send_at,attempts) values (?,null,'','',null,utc_timestamp(6),utc_timestamp(6),0)",hash);
        var previous=db.one("select * from email_login_codes where email_hash=? for update",hash);
        if(instant(previous,"next_send_at").isAfter(Instant.now()))return new Requested(60);
        while(sign(hash+":"+str(previous,"nonce")+":"+code).equals(previous.get("code_hash")))code=String.format(Locale.ROOT,"%06d",random.nextInt(1000000));
        mail.checkCapacity();boolean known=!users.isEmpty()&&!Boolean.TRUE.equals(users.getFirst().get("disabled"));
        String user=known?str(users.getFirst(),"id"):null,stamp=known?Json.hash(str(users.getFirst(),"password_hash")):null;
        db.jdbc.update("update email_login_codes set user_id=?,nonce=?,code_hash=?,password_stamp=?,expires_at=?,next_send_at=?,attempts=0 where email_hash=?",user,nonce,sign(hash+":"+nonce+":"+code),stamp,java.sql.Timestamp.from(expiry),java.sql.Timestamp.from(Instant.now().plusSeconds(60)),hash);
        if(known)mail.enqueue(email,"OpenBenchHub 登录验证码","你的 OpenBenchHub 登录验证码是："+code+"\n\n5分钟内有效，仅用于登录。请勿向任何人提供验证码。重新发送后旧验证码失效。\n如果不是你发起的请求，请忽略此邮件。",expiry);
        return new Requested(60);
    }
    @Transactional(noRollbackFor=ApiException.class)
    public AuthService.Session login(String rawEmail,String code,String ip){
        requireEnabled();String email=normalize(rawEmail),hash=sign("email:"+email);
        limits.check("email-code-check-ip:"+ip,60);limits.check("email-code-check-email:"+hash,20);
        var candidates=db.jdbc.queryForList("select user_id from email_login_codes where email_hash=?",hash);
        String userId=candidates.isEmpty()?null:str(candidates.getFirst(),"user_id");
        Map<String,Object> user=userId==null?null:db.one("select * from user_accounts where id=? for update",userId);
        var rows=db.jdbc.queryForList("select * from email_login_codes where email_hash=? for update",hash);if(rows.isEmpty())throw invalid();var saved=rows.getFirst();
        if(((Number)saved.get("attempts")).intValue()>=5||!instant(saved,"expires_at").isAfter(Instant.now()))throw invalid();
        db.jdbc.update("update email_login_codes set attempts=attempts+1 where email_hash=?",hash);
        if(user==null||!Objects.equals(userId,saved.get("user_id"))||Boolean.TRUE.equals(user.get("disabled"))||!email.equals(user.get("email"))||!Json.hash(str(user,"password_hash")).equals(saved.get("password_stamp"))||code==null||!code.matches("[0-9]{6}")||!MessageDigest.isEqual(sign(hash+":"+str(saved,"nonce")+":"+code).getBytes(StandardCharsets.US_ASCII),str(saved,"code_hash").getBytes(StandardCharsets.US_ASCII)))throw invalid();
        var session=auth.browserLoginWithEmailProof(userId,email,str(saved,"password_stamp"));db.jdbc.update("delete from email_login_codes where email_hash=?",hash);audit.record(userId,"EMAIL_CODE_LOGIN",userId,"");return session;
    }
    private static ApiException invalid(){return new ApiException(HttpStatus.UNAUTHORIZED,"INVALID_EMAIL_CODE","验证码无效或已过期，请重新获取。");}
    @Scheduled(fixedDelay=3600000)public void cleanup(){db.jdbc.update("delete from email_login_codes where expires_at<utc_timestamp(6)-interval 1 day limit 5000");}
}
