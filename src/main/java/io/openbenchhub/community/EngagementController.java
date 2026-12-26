package io.openbenchhub.community;

import io.openbenchhub.auth.*;
import io.openbenchhub.common.*;
import jakarta.servlet.http.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseCookie;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController @RequestMapping("/api/v1/engagement/{type}/{id}")
public class EngagementController {
    private final EngagementService service;private final RequestLimits limits;private final byte[] key;private final boolean secure;
    private final SecureRandom random=new SecureRandom();
    public EngagementController(EngagementService service,RequestLimits limits,@Value("${app.preview-key}") String secret,@Value("${app.public-base-url}") String base) {
        this.service=service;this.limits=limits;key=("obh-engagement-v1:"+secret).getBytes(StandardCharsets.UTF_8);secure=base.startsWith("https://");
    }
    private String hash(String value) {
        try {var mac=Mac.getInstance("HmacSHA256");mac.init(new SecretKeySpec(key,"HmacSHA256"));return HexFormat.of().formatHex(mac.doFinal(value.getBytes(StandardCharsets.UTF_8)));}
        catch(GeneralSecurityException e){throw new IllegalStateException(e);}
    }
    private String viewer(Actor actor,HttpServletRequest req,HttpServletResponse res) {
        if(actor!=null)return hash("account:"+actor.id());
        String name=secure?"__Host-obh_viewer":"obh_viewer",token=null;
        if(req.getCookies()!=null)for(var cookie:req.getCookies())if(name.equals(cookie.getName())) {
            var parts=cookie.getValue().split("\\.");
            if(parts.length==2 && parts[0].matches("[0-9a-f]{64}") && MessageDigest.isEqual(hash("cookie:"+parts[0]).getBytes(StandardCharsets.UTF_8),parts[1].getBytes(StandardCharsets.UTF_8)))token=parts[0];
        }
        if(token==null) {
            byte[] bytes=new byte[32];random.nextBytes(bytes);token=HexFormat.of().formatHex(bytes);
            res.addHeader("Set-Cookie",ResponseCookie.from(name,token+"."+hash("cookie:"+token)).httpOnly(true).secure(secure).sameSite("Lax").path("/").maxAge(31536000).build().toString());
        }
        return hash("anonymous:"+token);
    }
    @GetMapping public EngagementService.Stats stats(@PathVariable EngagementService.TargetType type,@PathVariable String id,@AuthenticationPrincipal Actor actor,HttpServletResponse res) {
        res.setHeader("Cache-Control","no-store");return service.stats(type,id,actor);
    }
    @PostMapping("/view") public EngagementService.Stats view(@PathVariable EngagementService.TargetType type,@PathVariable String id,@AuthenticationPrincipal Actor actor,HttpServletRequest req,HttpServletResponse res) {
        res.setHeader("Cache-Control","no-store");
        // Never trust forwarded headers supplied by clients; retain only a keyed digest.
        limits.check("content-view-ip:"+hash(req.getRemoteAddr()),600);
        String viewer=viewer(actor,req,res);limits.check("content-view:"+viewer,240);
        return service.view(type,id,viewer,actor);
    }
    @PutMapping("/like") public EngagementService.Stats like(@PathVariable EngagementService.TargetType type,@PathVariable String id,@AuthenticationPrincipal Actor actor,HttpServletResponse res) {
        res.setHeader("Cache-Control","no-store");limits.check("content-like:"+actor.id(),120);return service.like(type,id,actor,true);
    }
    @DeleteMapping("/like") public EngagementService.Stats unlike(@PathVariable EngagementService.TargetType type,@PathVariable String id,@AuthenticationPrincipal Actor actor,HttpServletResponse res) {
        res.setHeader("Cache-Control","no-store");limits.check("content-like:"+actor.id(),120);return service.like(type,id,actor,false);
    }
}
