package io.openbenchhub.auth;

import jakarta.servlet.http.*;
import jakarta.validation.Valid;
import java.time.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController @RequestMapping("/api/v1/auth/browser")
public class BrowserAuthController {
    @org.springframework.beans.factory.annotation.Autowired private RegistrationChallenge challenge;
    @org.springframework.beans.factory.annotation.Autowired private RegistrationPolicy registrationPolicy;
    @org.springframework.beans.factory.annotation.Autowired private EmailLoginService emailLogin;
    private final AuthService auth; private final RequestLimits limits; private final boolean secure;
    public BrowserAuthController(AuthService auth,RequestLimits limits,@Value("${app.public-base-url}") String base) {this.auth=auth;this.limits=limits;secure=base.startsWith("https://");}
    public record BrowserSession(Actor user,Instant expiresAt) {}
    public record EmailCodeRequest(@jakarta.validation.constraints.NotBlank @jakarta.validation.constraints.Email @jakarta.validation.constraints.Size(max=254)String email){}
    public record EmailCodeInput(@jakarta.validation.constraints.NotBlank @jakarta.validation.constraints.Email @jakarta.validation.constraints.Size(max=254)String email,@jakarta.validation.constraints.NotNull @jakarta.validation.constraints.Size(max=100)String code){}
    @GetMapping("/email-code/capabilities")public EmailLoginService.Capability emailCapabilities(){return emailLogin.capability();}
    @PostMapping("/email-code/request")public EmailLoginService.Requested requestEmailCode(@Valid @RequestBody EmailCodeRequest input,HttpServletRequest request){return emailLogin.request(input.email(),request.getRemoteAddr());}
    @PostMapping("/email-code/login")public ResponseEntity<BrowserSession> loginWithEmailCode(@Valid @RequestBody EmailCodeInput input,HttpServletRequest request){return result(emailLogin.login(input.email(),input.code(),request.getRemoteAddr()));}
    public static String cookie(HttpServletRequest req,boolean secure) {
        String name=secure?"__Host-obh_session":"obh_session";
        if(req.getCookies()!=null) for(var c:req.getCookies()) if(c.getName().equals(name)&&c.getValue().startsWith("obh_web_")&&c.getValue().length()<128) return c.getValue();
        return null;
    }
    private ResponseEntity<BrowserSession> result(AuthService.Session session) {
        return ResponseEntity.ok().header(HttpHeaders.SET_COOKIE,cookieValue(session.accessToken(),Duration.ofDays(7))).cacheControl(CacheControl.noStore()).body(new BrowserSession(session.user(),session.expiresAt()));
    }
    private String cookieValue(String raw,Duration age) {return ResponseCookie.from(secure?"__Host-obh_session":"obh_session",raw).httpOnly(true).secure(secure).path("/").sameSite("Lax").maxAge(age).build().toString();}
    @PostMapping("/login") public ResponseEntity<BrowserSession> login(@Valid @RequestBody AuthController.Credentials input,HttpServletRequest request) {
        limits.check("login-ip:"+request.getRemoteAddr(),60);limits.check("login-user:"+AccountRules.login(input.login()),20);
        return result(auth.browserLogin(input.login(),input.password()));
    }
    @PostMapping("/register") public ResponseEntity<BrowserSession> register(@Valid @RequestBody AuthController.Registration input,HttpServletRequest request) {
        limits.check("register:"+request.getRemoteAddr(),3);registrationPolicy.ensureOpen();challenge.verify(input.challengeToken(),request.getRemoteAddr());
        return result(auth.browserRegister(input.login(),input.password(),input.displayName(),request.getRemoteAddr()));
    }
    @GetMapping("/session") public ResponseEntity<BrowserSession> session(@AuthenticationPrincipal Actor actor,HttpServletRequest req) {
        String raw=cookie(req,secure);if(raw==null)throw new io.openbenchhub.common.ApiException(HttpStatus.UNAUTHORIZED,"UNAUTHENTICATED","Browser session required");
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new BrowserSession(actor,auth.expiresAt(raw)));
    }
    @PostMapping("/logout") public ResponseEntity<Void> logout(HttpServletRequest req) {
        String raw=cookie(req,secure);if(raw!=null)auth.logout(raw);
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE,cookieValue("",Duration.ZERO)).cacheControl(CacheControl.noStore()).build();
    }
}
