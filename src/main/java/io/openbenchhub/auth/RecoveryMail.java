package io.openbenchhub.auth;

import io.openbenchhub.common.*;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.*;
import javax.crypto.Cipher;
import javax.crypto.spec.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static io.openbenchhub.common.Db.*;

/** Encrypted, bounded retry queue. Neither secret links nor transport errors are logged. */
@Service public class RecoveryMail {
    private final Db db;private final Json json;private final boolean enabled;private final String from,frontend;private final byte[] key;private final int maxPerDay;
    private final JavaMailSenderImpl sender=new JavaMailSenderImpl();
    public RecoveryMail(Db db,Json json,@Value("${app.mail.enabled:false}")boolean enabled,@Value("${app.mail.host:}")String host,
        @Value("${app.mail.port:587}")int port,@Value("${app.mail.username:}")String username,@Value("${app.mail.password:}")String password,
        @Value("${app.mail.from:}")String from,@Value("${app.mail.starttls:true}")boolean tls,@Value("${app.mail.ssl:false}")boolean ssl,@Value("${app.mail.outbox-key:}")String key,
        @Value("${app.mail.max-per-day:100}")int maxPerDay,@Value("${app.frontend-base-url}")String frontend){
        this.db=db;this.json=json;this.enabled=enabled;this.from=from;this.key=key.isBlank()?new byte[0]:Base64.getDecoder().decode(key);this.maxPerDay=maxPerDay;
        if(maxPerDay<1)throw new IllegalArgumentException("Mail daily queue budget must be positive");
        this.frontend=frontend;
        if(enabled&&(host.isBlank()||from.isBlank()||this.key.length!=32))throw new IllegalStateException("Mail requires host, from and a base64 encoded 32-byte outbox key");
        sender.setHost(host);sender.setPort(port);sender.setUsername(username);sender.setPassword(password);sender.setDefaultEncoding("UTF-8");
        var p=sender.getJavaMailProperties();p.setProperty("mail.smtp.auth",Boolean.toString(!username.isBlank()));p.setProperty("mail.smtp.starttls.enable",Boolean.toString(tls));p.setProperty("mail.smtp.starttls.required",Boolean.toString(tls));p.setProperty("mail.smtp.ssl.enable",Boolean.toString(ssl));p.setProperty("mail.smtp.ssl.checkserveridentity","true");
        for(String s:List.of("connectiontimeout","timeout","writetimeout"))p.setProperty("mail.smtp."+s,"10000");
    }
    public boolean enabled(){return enabled;}
    private String encrypt(String raw){try{byte[] iv=new byte[12];new SecureRandom().nextBytes(iv);var cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.ENCRYPT_MODE,new SecretKeySpec(key,"AES"),new GCMParameterSpec(128,iv));byte[] encrypted=cipher.doFinal(raw.getBytes(StandardCharsets.UTF_8));return Base64.getEncoder().encodeToString(iv)+":"+Base64.getEncoder().encodeToString(encrypted);}catch(Exception ex){throw new IllegalStateException("Cannot encrypt mail queue");}}
    private String decrypt(String value){try{var parts=value.split(":");var cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.DECRYPT_MODE,new SecretKeySpec(key,"AES"),new GCMParameterSpec(128,Base64.getDecoder().decode(parts[0])));return new String(cipher.doFinal(Base64.getDecoder().decode(parts[1])),StandardCharsets.UTF_8);}catch(Exception ex){throw new IllegalStateException("Cannot decrypt mail queue");}}
    @Transactional(propagation=org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void checkCapacity(){
        if(!enabled)throw ApiException.conflict("邮件服务尚未配置。");
        var guard=db.one("select * from mail_send_guard where id=1 for update");long day=db.jdbc.queryForObject("select floor(unix_timestamp()/86400)",Long.class);
        int queued=((Number)guard.get("queued")).intValue();
        if(((Number)guard.get("day_id")).longValue()!=day){db.jdbc.update("update mail_send_guard set day_id=?,queued=0 where id=1",day);queued=0;}
        if(queued>=maxPerDay)throw ApiException.rateLimited(3600);
    }
    @Transactional public String enqueue(String email,String title,String body,Instant expiry){
        checkCapacity();String queued=id();
        db.jdbc.update("update mail_send_guard set queued=queued+1 where id=1");
        db.jdbc.update("insert into mail_outbox(id,payload,created_at,next_attempt_at,expires_at,status) values (?,?,?,?,?,'PENDING')",queued,encrypt(json.write(Map.of("email",email,"title",title,"body",body))),now(),now(),java.sql.Timestamp.from(expiry));return queued;
    }
    @Scheduled(fixedDelayString="${app.mail.poll-ms:5000}",initialDelayString="${app.mail.initial-delay-ms:5000}") @Transactional public void deliver(){
        if(!enabled)return;
        db.jdbc.update("update mail_outbox set payload='',status='EXPIRED' where status='PENDING' and expires_at<=?",now());
        var rows=db.jdbc.queryForList("select * from mail_outbox where status='PENDING' and next_attempt_at<=? order by created_at limit 5 for update skip locked",now());
        for(var r:rows){if(!instant(r,"expires_at").isAfter(Instant.now())){db.jdbc.update("update mail_outbox set payload='',status='EXPIRED' where id=?",r.get("id"));continue;}try{var value=json.tree(decrypt(str(r,"payload")));var message=sender.createMimeMessage();var helper=new MimeMessageHelper(message,true,"UTF-8");helper.setFrom(new jakarta.mail.internet.InternetAddress(from,"OpenBenchHub","UTF-8"));helper.setTo(value.path("email").asText());helper.setSubject(value.path("title").asText());helper.setText(value.path("body").asText(),MailTemplate.render(value.path("title").asText(),value.path("body").asText(),frontend));sender.send(message);db.jdbc.update("update mail_outbox set payload='',status='SENT' where id=?",r.get("id"));}
            catch(Exception ex){int attempts=((Number)r.get("attempts")).intValue()+1;db.jdbc.update("update mail_outbox set attempts=?,status=?,payload=if(?,'',payload),next_attempt_at=? where id=?",attempts,attempts>=6?"FAILED":"PENDING",attempts>=6,java.sql.Timestamp.from(Instant.now().plusSeconds(Math.min(900,30L*(1L<<attempts)))),r.get("id"));org.slf4j.LoggerFactory.getLogger(RecoveryMail.class).warn("Mail delivery failed; queue {} attempt {}",r.get("id"),attempts);}}
        db.jdbc.update("delete from mail_outbox where status<>'PENDING' and created_at < date_sub(utc_timestamp(),interval 30 day)");
        db.jdbc.update("delete from email_tokens where expires_at < utc_timestamp()");
    }
}
