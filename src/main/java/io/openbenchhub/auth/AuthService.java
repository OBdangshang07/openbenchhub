package io.openbenchhub.auth;

import io.openbenchhub.common.*;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuthService {
    private final Users users; private final Tokens tokens; private final PasswordEncoder passwords;private final Db db;
    private final Audit audit; private final int tokenHours; private final AgentAccessService agents; private final RegistrationPolicy registration;
    private final SecureRandom random = new SecureRandom();
    private final String dummyHash;
    public AuthService(Users users, Tokens tokens, PasswordEncoder passwords, Audit audit, AgentAccessService agents, RegistrationPolicy registration, Db db, @Value("${app.token-hours}") int tokenHours) {
        this.users = users; this.tokens = tokens; this.passwords = passwords; this.audit = audit; this.agents = agents; this.registration=registration; this.tokenHours = tokenHours;
        this.db=db;dummyHash = passwords.encode("UnusableTimingEqualizationValue-2026");
    }
    public record Session(String accessToken, String tokenType, Instant expiresAt, Actor user) {}
    @Transactional
    public Session register(String login, String password) {
        return register(login,password,null);
    }
    @Transactional
    public Session register(String login, String password,String displayName) {
        return register(login,password,displayName,null);
    }
    @Transactional
    public Session register(String login, String password,String displayName,String sourceIp) {
        login=AccountRules.login(login); AccountRules.password(password);
        registration.admit(sourceIp);
        if (users.findByLogin(login).isPresent()) throw ApiException.conflict("Login is unavailable");
        var user = new UserAccount(); user.login = login; user.displayName=AccountRules.displayName(displayName==null?login:displayName); user.passwordHash = passwords.encode(password); users.saveAndFlush(user);
        registration.recorded(user.id,sourceIp);
        audit.record(user.id, "USER_REGISTERED", user.id, ""); return issue(user);
    }
    @Transactional
    public Session login(String login, String password) {
        login=AccountRules.login(login);
        var user = users.lockByLogin(login).orElse(null);
        boolean matches = password!=null && password.getBytes(StandardCharsets.UTF_8).length<=72 && passwords.matches(password, user == null ? dummyHash : user.passwordHash);
        if (user == null || !matches || user.disabled) throw new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", "Invalid credentials");
        return issue(user);
    }
    @Transactional
    public void bootstrap(String login, String password) {
        if (login.isBlank()) return;
        if (!login.matches("[a-z0-9][a-z0-9_-]{2,63}")) throw new IllegalStateException("Invalid bootstrap admin login");
        if (users.findByLogin(login).isPresent()) return;
        AccountRules.password(password);
        var user = new UserAccount(); user.login = login; user.displayName=login; user.passwordHash = passwords.encode(password); user.role = "SUPER_ADMIN";
        users.saveAndFlush(user); audit.record(user.id, "SUPER_ADMIN_BOOTSTRAPPED", user.id, "Created by deployment configuration");
    }
    @Transactional public Session browserLogin(String login,String password) { return browserSession(login(login,password)); }
    @Transactional public Session browserRegister(String login,String password,String displayName) { return browserSession(register(login,password,displayName)); }
    @Transactional public Session browserRegister(String login,String password,String displayName,String sourceIp) { return browserSession(register(login,password,displayName,sourceIp)); }
    private Session browserSession(Session previous) {
        tokens.deleteById(Json.hash(previous.accessToken()));
        return issue(users.findById(previous.user().id()).orElseThrow(),true);
    }
    public Instant expiresAt(String raw) { return tokens.findById(Json.hash(raw)).map(t -> t.expiresAt).orElse(null); }
    private Session issue(UserAccount user) { return issue(user,false); }
    private Session issue(UserAccount user,boolean browser) {
        return issue(user.id,user.login,user.role,user.displayName,browser);
    }
    private Session issue(String userId,String login,String role,String displayName,boolean browser) {
        byte[] bytes = new byte[32]; random.nextBytes(bytes);
        String raw = (browser ? "obh_web_" : "")+Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        var token = new AuthToken(); token.tokenHash = Json.hash(raw); token.userId = userId;
        token.expiresAt = Instant.now().plus(browser ? 168 : tokenHours, ChronoUnit.HOURS); tokens.save(token);
        return new Session(raw, "Bearer", token.expiresAt, new Actor(userId,login,role,displayName));
    }
    @Transactional(propagation=org.springframework.transaction.annotation.Propagation.MANDATORY)
    public Session browserLoginWithEmailProof(String userId,String email,String passwordStamp){
        var user=db.one("select * from user_accounts where id=? for update",userId);
        if(Boolean.TRUE.equals(user.get("disabled"))||!email.equals(user.get("email"))||!passwordStamp.equals(Json.hash(Db.str(user,"password_hash"))))throw new ApiException(HttpStatus.UNAUTHORIZED,"INVALID_EMAIL_CODE","验证码无效或已过期，请重新获取。");
        return issue(userId,Db.str(user,"login"),Db.str(user,"role"),Db.str(user,"display_name"),true);
    }
    public Actor authenticate(String raw) {
        if (raw.startsWith("obh_agent_")) return agents.authenticate(raw);
        var token = tokens.findById(Json.hash(raw)).orElse(null);
        if (token == null || token.expiresAt.isBefore(Instant.now())) return null;
        return users.findById(token.userId).filter(u -> !u.disabled).map(u -> new Actor(u.id, u.login, u.role,u.displayName)).orElse(null);
    }
    @Transactional public void logout(String raw) { if (raw.startsWith("obh_agent_")) agents.logout(raw); else tokens.deleteById(Json.hash(raw)); }
    @Scheduled(fixedDelay = 3600000) @Transactional public void cleanup() { tokens.deleteByExpiresAtBefore(Instant.now()); }
}
