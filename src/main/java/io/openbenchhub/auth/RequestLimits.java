package io.openbenchhub.auth;

import io.openbenchhub.common.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.annotation.*;

@Component
public class RequestLimits {
    private final Db db;
    public RequestLimits(Db db){this.db=db;}
    @Transactional(propagation=Propagation.REQUIRES_NEW,noRollbackFor=ApiException.class)
    public void check(String key,int limit){
        long window=db.jdbc.queryForObject("select floor(unix_timestamp()/900)",Long.class);String hash=Json.hash(key);
        db.jdbc.update("insert into request_limits values (?,?,1) on duplicate key update hits=least(hits+1,1000000000)",hash,window);
        if(db.jdbc.queryForObject("select hits from request_limits where key_hash=? and window_id=?",Integer.class,hash,window)>limit)
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS,"RATE_LIMITED","Too many requests; retry at the next 15-minute window");
    }
    @Scheduled(fixedDelay=900000) public void cleanup(){db.jdbc.update("delete from request_limits where window_id < floor(unix_timestamp()/900)-2");}
}
