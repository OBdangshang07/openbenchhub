package io.openbenchhub.auth;

import io.openbenchhub.common.*;
import org.springframework.stereotype.Component;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.annotation.*;

@Component
public class RequestLimits {
    private final Db db;
    public RequestLimits(Db db){this.db=db;}
    @Transactional(propagation=Propagation.REQUIRES_NEW,noRollbackFor=ApiException.class)
    public void check(String key,int limit){
        long current=db.jdbc.queryForObject("select unix_timestamp()",Long.class),window=current/900;String hash=Json.hash(key);
        db.jdbc.update("insert into request_limits values (?,?,1) on duplicate key update hits=least(hits+1,1000000000)",hash,window);
        if(db.jdbc.queryForObject("select hits from request_limits where key_hash=? and window_id=?",Integer.class,hash,window)>limit)
            throw ApiException.rateLimited(900-current%900);
    }
    @Transactional(propagation=Propagation.REQUIRES_NEW,noRollbackFor=ApiException.class)
    public void checkDaily(String key,int limit){
        long current=db.jdbc.queryForObject("select unix_timestamp()",Long.class),day=current/86400;String hash=Json.hash(key);
        db.jdbc.update("insert into daily_request_limits values (?,?,1) on duplicate key update hits=least(hits+1,1000000000)",hash,day);
        if(db.jdbc.queryForObject("select hits from daily_request_limits where key_hash=? and day_id=?",Integer.class,hash,day)>limit)throw ApiException.rateLimited(86400-current%86400);
    }
    @Scheduled(fixedDelay=900000) public void cleanup(){db.jdbc.update("delete from request_limits where window_id < floor(unix_timestamp()/900)-2");db.jdbc.update("delete from daily_request_limits where day_id<floor(unix_timestamp()/86400)-1");}
}
