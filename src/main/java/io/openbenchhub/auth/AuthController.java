package io.openbenchhub.auth;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController @RequestMapping("/api/v1/auth")
public class AuthController {
    private final AuthService auth; private final RequestLimits limits;
    public AuthController(AuthService auth, RequestLimits limits) { this.auth = auth; this.limits = limits; }
    public record Credentials(@NotBlank @Pattern(regexp = "[a-z0-9][a-z0-9_-]{2,63}") String login,
                              @NotBlank @Size(min = 12, max = 72) String password) {}
    @PostMapping("/register") @ResponseStatus(HttpStatus.CREATED)
    public AuthService.Session register(@Valid @RequestBody Credentials input, HttpServletRequest request) {
        limits.check("register:" + request.getRemoteAddr(), 10); return auth.register(input.login, input.password);
    }
    @PostMapping("/login")
    public AuthService.Session login(@Valid @RequestBody Credentials input, HttpServletRequest request) {
        limits.check("login-ip:" + request.getRemoteAddr(), 60); limits.check("login-user:" + input.login, 20);
        return auth.login(input.login, input.password);
    }
    @GetMapping("/me") public Actor me(@AuthenticationPrincipal Actor actor) { return actor; }
    @PostMapping("/logout") @ResponseStatus(HttpStatus.NO_CONTENT)
    public void logout(@RequestHeader("Authorization") String header) { auth.logout(header.substring(7)); }
}
