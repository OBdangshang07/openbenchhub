package io.openbenchhub.common;

import io.openbenchhub.auth.Actor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

/** Must share the mutation transaction: a replay can never observe a half-created resource. */
@Service
public class WriteReceipts {
    private final Db db; private final Json json;
    public WriteReceipts(Db db, Json json) {this.db=db;this.json=json;}
    private String key(String operation,String key) {
        if(!key.matches("[A-Za-z0-9_-]{8,80}")) throw ApiException.bad("Idempotency-Key must contain 8–80 ASCII letters, digits, underscores or hyphens");
        return Json.hash(operation+":"+key);
    }
    @Transactional(propagation=Propagation.MANDATORY)
    public String reserve(Actor actor,String operation,String idempotencyKey,Object body) {
        if(idempotencyKey==null) return null;
        String hash=key(operation,idempotencyKey),requestHash=Json.hash(json.canonical(body));
        db.jdbc.update("insert into api_write_receipts(owner_id,key_hash,request_hash,created_at) values (?,?,?,UTC_TIMESTAMP(6)) on duplicate key update key_hash=key_hash",actor.id(),hash,requestHash);
        var row=db.one("select * from api_write_receipts where owner_id=? and key_hash=? for update",actor.id(),hash);
        if(!requestHash.equals(Db.str(row,"request_hash"))) throw ApiException.conflict("This Idempotency-Key belongs to different content");
        return Db.str(row,"target_id");
    }
    @Transactional(propagation=Propagation.MANDATORY)
    public void complete(Actor actor,String operation,String idempotencyKey,String target) {
        if(idempotencyKey!=null) db.jdbc.update("update api_write_receipts set target_id=? where owner_id=? and key_hash=?",target,actor.id(),key(operation,idempotencyKey));
    }
}
