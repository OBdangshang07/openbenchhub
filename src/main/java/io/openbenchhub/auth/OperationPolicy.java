package io.openbenchhub.auth;

import io.openbenchhub.common.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

/** Successful writes consume a rolling 24-hour budget in their business transaction. */
@Service
public class OperationPolicy {
    public enum Operation { BENCHMARK_CREATE, BENCHMARK_REVIEW, SUITE_CREATE, SUBMISSION_CREATE, SUBMISSION_PUBLISH, COMMENT, UPLOAD_FILES, UPLOAD_BYTES, VOTE, MODEL_METADATA_UPDATE }
    private static final Map<Operation,long[]> DEFAULTS=Map.of(
        Operation.BENCHMARK_CREATE,new long[]{5,30},Operation.BENCHMARK_REVIEW,new long[]{3,15},
        Operation.SUITE_CREATE,new long[]{3,15},Operation.SUBMISSION_CREATE,new long[]{20,150},
        Operation.SUBMISSION_PUBLISH,new long[]{10,100},Operation.COMMENT,new long[]{20,100},
        Operation.UPLOAD_FILES,new long[]{30,200},Operation.UPLOAD_BYTES,new long[]{1073741824L,10737418240L},
        Operation.VOTE,new long[]{100,500},Operation.MODEL_METADATA_UPDATE,new long[]{200,2000});
    private final Db db; private final boolean enabled;
    public OperationPolicy(Db db,@Value("${app.security.quotas.enabled:true}")boolean enabled){this.db=db;this.enabled=enabled;}
    @Transactional(propagation=Propagation.MANDATORY)
    public Map<String,Object> active(Actor actor) {
        var user=db.one("select id,role,disabled,trust_level,votes_excluded from user_accounts where id=? for update",actor.id());
        if(Boolean.TRUE.equals(user.get("disabled")) || actor.agentGrantId()==null&&!actor.role().equals(Db.str(user,"role")))throw ApiException.forbidden();
        if(actor.agentGrantId()!=null&&!db.jdbc.queryForObject("select exists(select 1 from agent_grants where id=? and owner_id=? and revoked_at is null and expires_at>UTC_TIMESTAMP(6))",Boolean.class,actor.agentGrantId(),actor.id()))throw ApiException.forbidden();
        return user;
    }
    @Transactional(propagation=Propagation.MANDATORY)
    public void consume(Actor actor,Operation operation,long units){
        if(units<1)throw ApiException.bad("操作额度必须大于零。");
        var user=active(actor);
        if(!enabled || actor.admin())return;
        long limit=DEFAULTS.get(operation)["TRUSTED".equals(Db.str(user,"trust_level"))?1:0];
        long used=used(actor.id(),operation);
        if(units>limit-used)throw ApiException.budgetLimited();
        db.jdbc.update("insert into security_operation_usage values (?,?,?,?,UTC_TIMESTAMP(6))",Db.id(),actor.id(),operation.name(),units);
    }
    private long used(String user,Operation operation){return db.jdbc.queryForObject("select coalesce(sum(units),0) from security_operation_usage where user_id=? and operation=? and created_at>UTC_TIMESTAMP(6)-interval 1 day",Long.class,user,operation.name());}
    public record Budget(String operation,long used,long limit){}
    public record Status(String trustLevel,boolean enabled,List<Budget> budgets){}
    public Status status(Actor actor){var user=db.one("select trust_level from user_accounts where id=?",actor.id());int tier="TRUSTED".equals(Db.str(user,"trust_level"))?1:0;return new Status(Db.str(user,"trust_level"),enabled,Arrays.stream(Operation.values()).map(op->new Budget(op.name(),used(actor.id(),op),actor.admin()?Long.MAX_VALUE:DEFAULTS.get(op)[tier])).toList());}
    @Scheduled(fixedDelay=3600000) public void cleanup(){db.jdbc.update("delete from security_operation_usage where created_at<UTC_TIMESTAMP(6)-interval 7 day limit 5000");}
}
