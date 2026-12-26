package io.openbenchhub.auth;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController @RequestMapping("/api/v1/auth")
public class AuthController {
    @org.springframework.beans.factory.annotation.Autowired private RegistrationChallenge challenge;
    @org.springframework.beans.factory.annotation.Autowired private RegistrationPolicy registrationPolicy;
    private final AuthService auth; private final RequestLimits limits;
    public AuthController(AuthService auth, RequestLimits limits) { this.auth = auth; this.limits = limits; }
    public record Credentials(@NotBlank @Size(max=64) String login, @NotNull @Size(max=1024) String password) {}
    public record Registration(@NotBlank @Size(max=64) String login, @NotNull @Size(max=1024) String password,
        @Size(max=160) @io.swagger.v3.oas.annotations.media.Schema(nullable=true) String displayName,
        @Size(max=2048) @io.swagger.v3.oas.annotations.media.Schema(nullable=true) String challengeToken) {
        public Registration(String login,String password,String displayName){this(login,password,displayName,null);}
    }
    public record RegistrationCapability(boolean enabled,RegistrationChallenge.Capability challenge){}
    @GetMapping("/registration/capabilities") public RegistrationCapability registrationCapabilities(){return new RegistrationCapability(registrationPolicy.enabled(),challenge.capability());}
    @PostMapping("/register") @ResponseStatus(HttpStatus.CREATED)
    public AuthService.Session register(@Valid @RequestBody Registration input, HttpServletRequest request) {
        limits.check("register:" + request.getRemoteAddr(), 3);registrationPolicy.ensureOpen();challenge.verify(input.challengeToken,request.getRemoteAddr());
        return auth.register(input.login, input.password,input.displayName,request.getRemoteAddr());
    }
    @PostMapping("/login")
    public AuthService.Session login(@Valid @RequestBody Credentials input, HttpServletRequest request) {
        limits.check("login-ip:" + request.getRemoteAddr(), 60); limits.check("login-user:" + AccountRules.login(input.login), 20);
        return auth.login(input.login, input.password);
    }
    @GetMapping("/me") public Actor me(@AuthenticationPrincipal Actor actor) { return actor; }
    @PostMapping("/logout") @ResponseStatus(HttpStatus.NO_CONTENT)
    public void logout(@RequestHeader("Authorization") String header) { auth.logout(header.substring(7)); }
}
