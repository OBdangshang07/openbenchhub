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
    private final Users users; private final Tokens tokens; private final PasswordEncoder passwords;
    private final Audit audit; private final int tokenHours;
    private final SecureRandom random = new SecureRandom();
    private final String dummyHash;
    public AuthService(Users users, Tokens tokens, PasswordEncoder passwords, Audit audit, @Value("${app.token-hours}") int tokenHours) {
        this.users = users; this.tokens = tokens; this.passwords = passwords; this.audit = audit; this.tokenHours = tokenHours;
        dummyHash = passwords.encode("UnusableTimingEqualizationValue-2026");
    }
    public record Session(String accessToken, String tokenType, Instant expiresAt, Actor user) {}
    @Transactional
    public Session register(String login, String password) {
        validatePassword(password);
        if (users.findByLogin(login).isPresent()) throw ApiException.conflict("Login is unavailable");
        var user = new UserAccount(); user.login = login; user.passwordHash = passwords.encode(password); users.saveAndFlush(user);
        audit.record(user.id, "USER_REGISTERED", user.id, ""); return issue(user);
    }
    @Transactional
    public Session login(String login, String password) {
        var user = users.findByLogin(login).orElse(null);
        boolean matches = passwords.matches(password, user == null ? dummyHash : user.passwordHash);
        if (user == null || !matches || user.disabled) throw new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", "Invalid credentials");
        return issue(user);
    }
    @Transactional
    public void bootstrap(String login, String password) {
        if (login.isBlank()) return;
        if (!login.matches("[a-z0-9][a-z0-9_-]{2,63}")) throw new IllegalStateException("Invalid bootstrap admin login");
        if (users.findByLogin(login).isPresent()) return;
        validatePassword(password);
        var user = new UserAccount(); user.login = login; user.passwordHash = passwords.encode(password); user.role = "ADMIN";
        users.saveAndFlush(user); audit.record(user.id, "ADMIN_BOOTSTRAPPED", user.id, "Created by deployment configuration");
    }
    private Session issue(UserAccount user) {
        byte[] bytes = new byte[32]; random.nextBytes(bytes);
        String raw = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        var token = new AuthToken(); token.tokenHash = Json.hash(raw); token.userId = user.id;
        token.expiresAt = Instant.now().plus(tokenHours, ChronoUnit.HOURS); tokens.save(token);
        return new Session(raw, "Bearer", token.expiresAt, new Actor(user.id, user.login, user.role));
    }
    public Actor authenticate(String raw) {
        var token = tokens.findById(Json.hash(raw)).orElse(null);
        if (token == null || token.expiresAt.isBefore(Instant.now())) return null;
        return users.findById(token.userId).filter(u -> !u.disabled).map(u -> new Actor(u.id, u.login, u.role)).orElse(null);
    }
    @Transactional public void logout(String raw) { tokens.deleteById(Json.hash(raw)); }
    @Scheduled(fixedDelay = 3600000) @Transactional public void cleanup() { tokens.deleteByExpiresAtBefore(Instant.now()); }
    private void validatePassword(String password) {
        int length = password.getBytes(StandardCharsets.UTF_8).length;
        if (length < 12 || length > 72) throw ApiException.bad("Password must contain 12 to 72 UTF-8 bytes");
    }
}
