package io.openbenchhub.auth;

import io.openbenchhub.common.*;
import jakarta.validation.constraints.*;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Isolation;

@Service
public class AgentAccessService {
    private final Db db; private final Audit audit; private final String frontend;
    private final SecureRandom random = new SecureRandom();
    public AgentAccessService(Db db, Audit audit, @Value("${app.frontend-base-url}") String frontend) { this.db=db; this.audit=audit; this.frontend=frontend.replaceAll("/$", ""); }
    public record StartInput(@NotBlank @Size(max=80) String clientName, @NotEmpty @Size(max=4) Set<@NotBlank String> scopes, @Min(1) @Max(24) int tokenHours) {}
    public record StartResult(String deviceCode, String userCode, String verificationUri, String verificationUriComplete, Instant expiresAt, int intervalSeconds) {}
    public record DecideInput(@NotBlank @Size(max=16) String userCode, boolean approve, @NotNull @Size(max=4) Set<String> scopes) {}
    public record DeviceView(String clientName, Set<String> requestedScopes, String status, Instant expiresAt, int tokenHours) {}
    public record GrantView(String id, String clientName, Set<String> scopes, Instant createdAt, Instant expiresAt, String status) {}
    public enum GrantStatus { ALL, ACTIVE, EXPIRED, REVOKED }
    public record PollResult(String status, int intervalSeconds, String accessToken, Instant expiresAt, Set<String> scopes) {}
    private String secret() { byte[] b=new byte[32]; random.nextBytes(b); return Base64.getUrlEncoder().withoutPadding().encodeToString(b); }
    private Set<String> scopes(String value) { return value == null || value.isBlank() ? Set.of() : Set.copyOf(Arrays.asList(value.split(","))); }
    private String scopeString(Set<String> value) { return String.join(",", new TreeSet<>(value)); }
    private void validateScopes(Set<String> value) {
        if (value == null || value.isEmpty() || !AgentPermissions.SCOPES.containsAll(value)) throw ApiException.bad("Choose supported Agent permissions");
        if (value.contains(AgentPermissions.PUBLISH) && !value.contains(AgentPermissions.WRITE)) throw ApiException.bad("Publishing also requires submission upload permission");
    }
    private String codeHash(String code) {
        String normalized=code.replace("-", "").toUpperCase(Locale.ROOT);
        if (!normalized.matches("[ABCDEFGHJKLMNPQRSTUVWXYZ23456789]{8}")) throw ApiException.bad("Enter the eight-character authorization code shown by your CLI");
        return Json.hash(normalized);
    }
    @Transactional public StartResult start(StartInput input) {
        validateScopes(input.scopes());
        String alphabet="ABCDEFGHJKLMNPQRSTUVWXYZ23456789", code="";
        for(int i=0;i<8;i++) code+=alphabet.charAt(random.nextInt(alphabet.length()));
        String device=secret(), display=code.substring(0,4)+"-"+code.substring(4);
        Instant now=Instant.now(), expiry=now.plusSeconds(600);
        db.jdbc.update("insert into agent_device_authorizations(id,device_hash,user_code_hash,client_name,requested_scopes,status,created_at,expires_at,token_hours) values (?,?,?,?,?,'PENDING',?,?,?)",
            Db.id(),Json.hash(device),Json.hash(code),input.clientName().trim(),scopeString(input.scopes()),Timestamp.from(now),Timestamp.from(expiry),input.tokenHours());
        return new StartResult(device,display,frontend+"/agent/authorize",frontend+"/agent/authorize?code="+display,expiry,5);
    }
    public DeviceView inspect(String code) {
        var row=db.one("select * from agent_device_authorizations where user_code_hash=?",codeHash(code));
        return new DeviceView(Db.str(row,"client_name"),scopes(Db.str(row,"requested_scopes")),state(row),Db.instant(row,"expires_at"),((Number)row.get("token_hours")).intValue());
    }
    private String state(Map<String,Object> row) { return Db.instant(row,"expires_at").isAfter(Instant.now()) ? Db.str(row,"status") : "EXPIRED"; }
    @Transactional public DeviceView decide(Actor actor, DecideInput input) {
        if(actor.agentGrantId()!=null) throw ApiException.forbidden();
        // Lock the account before the request, matching token exchange and account-wide revocation.
        var user=db.one("select * from user_accounts where id=? for update",actor.id());
        if(Boolean.TRUE.equals(user.get("disabled"))) throw ApiException.forbidden();
        var row=db.one("select * from agent_device_authorizations where user_code_hash=? for update",codeHash(input.userCode()));
        if(!state(row).equals("PENDING")) throw ApiException.conflict("Authorization request is no longer pending");
        if(input.approve()) {
            validateScopes(input.scopes());
            if(!scopes(Db.str(row,"requested_scopes")).containsAll(input.scopes())) throw ApiException.bad("Cannot grant permissions that were not requested");
        }
        db.jdbc.update("update agent_device_authorizations set owner_id=?,approved_scopes=?,status=? where id=?",actor.id(),scopeString(input.scopes()),input.approve()?"APPROVED":"DENIED",row.get("id"));
        audit.record(actor.id(),input.approve()?"AGENT_AUTH_APPROVED":"AGENT_AUTH_DENIED",Db.str(row,"id"),input.approve()?scopeString(input.scopes()):"");
        return inspect(input.userCode());
    }
    @Transactional public PollResult poll(String deviceCode) {
        var candidates=db.jdbc.queryForList("select * from agent_device_authorizations where device_hash=?",Json.hash(deviceCode));
        if(candidates.isEmpty()) return new PollResult("INVALID",5,null,null,Set.of());
        var initial=candidates.getFirst();
        if(Db.str(initial,"owner_id")!=null) db.one("select id from user_accounts where id=? for update",initial.get("owner_id"));
        var row=db.one("select * from agent_device_authorizations where id=? for update",initial.get("id"));
        String status=state(row);
        if(!Set.of("PENDING","APPROVED").contains(status)) return new PollResult(status,5,null,null,Set.of());
        Instant last=Db.instant(row,"last_polled_at"), now=Instant.now();
        if(last!=null && last.plusSeconds(5).isAfter(now)) return new PollResult("SLOW_DOWN",5,null,null,Set.of());
        db.jdbc.update("update agent_device_authorizations set last_polled_at=? where id=?",Timestamp.from(now),row.get("id"));
        if(status.equals("PENDING")) return new PollResult(status,5,null,null,Set.of());
        // Approval may have completed after the initial read; do not issue without the account lock.
        if(Db.str(initial,"owner_id")==null) return new PollResult("PENDING",5,null,null,Set.of());
        var user=db.one("select * from user_accounts where id=?",row.get("owner_id"));
        if(Boolean.TRUE.equals(user.get("disabled"))) return new PollResult("DENIED",5,null,null,Set.of());
        String token="obh_agent_"+secret(), id=Db.id();
        Instant expires=now.plusSeconds(((Number)row.get("token_hours")).longValue()*3600);
        db.jdbc.update("insert into agent_grants(id,owner_id,token_hash,client_name,scopes,created_at,expires_at) values (?,?,?,?,?,?,?)",
            id,row.get("owner_id"),Json.hash(token),row.get("client_name"),row.get("approved_scopes"),Timestamp.from(now),Timestamp.from(expires));
        db.jdbc.update("update agent_device_authorizations set status='CONSUMED',grant_id=? where id=?",id,row.get("id"));
        audit.record(Db.str(row,"owner_id"),"AGENT_TOKEN_ISSUED",id,Db.str(row,"approved_scopes"));
        return new PollResult("AUTHORIZED",5,token,expires,scopes(Db.str(row,"approved_scopes")));
    }
    public Actor authenticate(String raw) {
        var rows=db.jdbc.queryForList("select g.*,u.login,u.display_name,u.disabled from agent_grants g join user_accounts u on u.id=g.owner_id where g.token_hash=? and g.revoked_at is null and g.expires_at>UTC_TIMESTAMP(6)",Json.hash(raw));
        if(rows.isEmpty() || Boolean.TRUE.equals(rows.getFirst().get("disabled"))) return null;
        var g=rows.getFirst(); return new Actor(Db.str(g,"owner_id"),Db.str(g,"login"),"USER",Db.str(g,"display_name"),scopes(Db.str(g,"scopes")),Db.str(g,"id"));
    }
    private GrantView view(Map<String,Object> row) {
        return view(row,Instant.now());
    }
    private GrantView view(Map<String,Object> row,Instant now) {
        String status=row.get("revoked_at")!=null?"REVOKED":Db.instant(row,"expires_at").isAfter(now)?"ACTIVE":"EXPIRED";
        return new GrantView(Db.str(row,"id"),Db.str(row,"client_name"),scopes(Db.str(row,"scopes")),Db.instant(row,"created_at"),Db.instant(row,"expires_at"),status);
    }
    public List<GrantView> list(Actor actor) { return db.jdbc.queryForList("select * from agent_grants where owner_id=? order by created_at desc,id desc limit 100",actor.id()).stream().map(this::view).toList(); }
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public PageResult<GrantView> page(Actor actor,GrantStatus status,int page,int size) {
        if(actor.agentGrantId()!=null)throw ApiException.forbidden();
        int offset=Db.offset(page,size);
        Instant now=Instant.now();
        String condition=switch(status) {
            case ALL -> "";
            case ACTIVE -> " and revoked_at is null and expires_at>?";
            case EXPIRED -> " and revoked_at is null and expires_at<=?";
            case REVOKED -> " and revoked_at is not null";
        };
        var arguments=new ArrayList<Object>();arguments.add(actor.id());
        if(status==GrantStatus.ACTIVE || status==GrantStatus.EXPIRED)arguments.add(Timestamp.from(now));
        String from=" from agent_grants where owner_id=?"+condition;
        long total=db.jdbc.queryForObject("select count(*)"+from,Long.class,arguments.toArray());
        arguments.add(size);arguments.add(offset);
        var items=db.jdbc.queryForList("select *"+from+" order by created_at desc,id desc limit ? offset ?",arguments.toArray())
            .stream().map(row->view(row,now)).toList();
        return new PageResult<>(items,page,size,total,(int)((total+size-1)/size));
    }
    @Transactional public void revokeOwnedGrants(Actor actor) {
        if(actor.agentGrantId()!=null)throw ApiException.forbidden();
        db.one("select id from user_accounts where id=? for update",actor.id());
        revokeAll(actor.id());
        audit.record(actor.id(),"AGENT_ALL_REVOKED",actor.id(),"Browser sessions remain active");
    }
    public GrantView session(Actor actor) {
        if(actor.agentGrantId()==null) throw ApiException.bad("This endpoint requires an Agent credential");
        return view(db.one("select * from agent_grants where id=? and owner_id=?",actor.agentGrantId(),actor.id()));
    }
    @Transactional public void revoke(Actor actor, String id) {
        db.one("select id from user_accounts where id=? for update",actor.id());
        var row=db.one("select * from agent_grants where id=? and owner_id=? for update",id,actor.id());
        if(row.get("revoked_at")==null) {
            db.jdbc.update("update agent_grants set revoked_at=UTC_TIMESTAMP(6) where id=?",id);
            audit.record(actor.id(),"AGENT_TOKEN_REVOKED",id,"");
        }
    }
    @Transactional public void logout(String raw) { var actor=authenticate(raw); if(actor!=null) revoke(actor,actor.agentGrantId()); }
    public void revokeAll(String owner) {
        db.jdbc.update("update agent_grants set revoked_at=coalesce(revoked_at,UTC_TIMESTAMP(6)) where owner_id=?",owner);
        db.jdbc.update("update agent_device_authorizations set status='DENIED' where owner_id=? and status='APPROVED'",owner);
    }
}
