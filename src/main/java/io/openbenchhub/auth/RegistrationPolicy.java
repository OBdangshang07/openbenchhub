package io.openbenchhub.auth;

import io.openbenchhub.common.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

/** Private, bounded retention of ingress IPs; no passwords, headers or browser fingerprints. */
@Service
public class RegistrationPolicy {
    private final Db db; private final boolean enabled; private final int hourlyLimit,dailyIpLimit;
    public RegistrationPolicy(Db db,@Value("${app.registration.enabled:true}") boolean enabled,
            @Value("${app.registration.global-per-hour:30}") int hourlyLimit,
            @Value("${app.registration.ip-per-day:5}") int dailyIpLimit) {
        if(hourlyLimit<1 || dailyIpLimit<1)throw new IllegalArgumentException("Registration limits must be positive");
        this.db=db;this.enabled=enabled;this.hourlyLimit=hourlyLimit;this.dailyIpLimit=dailyIpLimit;
    }
    @Transactional(propagation=Propagation.MANDATORY)
    public void admit(String ip) {
        ensureOpen();
        db.one("select id from registration_guard where id=1 for update");
        if(db.jdbc.queryForObject("select count(*) from user_accounts where created_at>UTC_TIMESTAMP(6)-interval 1 hour",Long.class)>=hourlyLimit)
            throw ApiException.rateLimited(3600);
        if(ip!=null && db.jdbc.queryForObject("select count(*) from registration_sources where source_ip=? and created_at>UTC_TIMESTAMP(6)-interval 1 day",Long.class,ip)>=dailyIpLimit)
            throw ApiException.rateLimited(86400);
    }
    public boolean enabled(){return enabled;}
    public void ensureOpen(){if(!enabled)throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE,"REGISTRATION_PAUSED","注册暂时暂停，请稍后再试。已有账号仍可登录。");}
    @Transactional(propagation=Propagation.MANDATORY)
    public void recorded(String user,String ip) {
        if(ip!=null)db.jdbc.update("insert into registration_sources(user_id,source_ip,created_at) values (?,?,UTC_TIMESTAMP(6))",user,ip.length()>64?ip.substring(0,64):ip);
    }
    @Scheduled(fixedDelay=3600000) @Transactional
    public void cleanup(){db.jdbc.update("delete from registration_sources where created_at<UTC_TIMESTAMP(6)-interval 30 day");}
}
