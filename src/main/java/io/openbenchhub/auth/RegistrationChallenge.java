package io.openbenchhub.auth;

import io.openbenchhub.common.*;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

/** Server-only Turnstile verification, bound to hostname/action, with durable replay protection. */
@Service
public class RegistrationChallenge {
    private final Db db;private final Json json;private final boolean enabled;private final String siteKey,secret,hostname;
    private final URI endpoint;private final HttpClient client=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).followRedirects(HttpClient.Redirect.NEVER).build();
    public RegistrationChallenge(Db db,Json json,@Value("${app.security.turnstile.enabled:false}")boolean enabled,
        @Value("${app.security.turnstile.site-key:}")String siteKey,@Value("${app.security.turnstile.secret-key:}")String secret,
        @Value("${app.frontend-base-url}")String frontend,@Value("${app.security.turnstile.verify-url:https://challenges.cloudflare.com/turnstile/v0/siteverify}")String endpoint){
        this.db=db;this.json=json;this.enabled=enabled;this.siteKey=siteKey;this.secret=secret;this.hostname=URI.create(frontend).getHost();this.endpoint=URI.create(endpoint);
        boolean local=Set.of("localhost","127.0.0.1","[::1]").contains(this.endpoint.getHost());
        if(!this.endpoint.getScheme().equals("https")&&!local)throw new IllegalArgumentException("Challenge verification requires HTTPS");
        if(enabled&&(siteKey.isBlank()||secret.isBlank()))throw new IllegalStateException("Turnstile requires site and secret keys");
    }
    public record Capability(boolean required,String siteKey){}
    public Capability capability(){return new Capability(enabled,enabled?siteKey:"");}
    @Transactional(propagation=Propagation.REQUIRES_NEW,noRollbackFor=ApiException.class)
    public void verify(String token,String ip){
        if(!enabled)return;
        if(token==null||token.isBlank()||token.length()>2048)throw denied();
        int inserted=db.jdbc.update("insert ignore into challenge_tokens values (?,UTC_TIMESTAMP(6)+interval 10 minute)",Json.hash(token));
        if(inserted!=1)throw denied();
        try {
            String body="secret="+encode(secret)+"&response="+encode(token)+"&remoteip="+encode(ip);
            var response=client.send(HttpRequest.newBuilder(endpoint).timeout(Duration.ofSeconds(6)).header("Content-Type","application/x-www-form-urlencoded").POST(HttpRequest.BodyPublishers.ofString(body)).build(),HttpResponse.BodyHandlers.ofInputStream());
            try(var stream=response.body()) {
                byte[] bytes=stream.readNBytes(16385);if(response.statusCode()!=200||bytes.length>16384)throw denied();
                var result=json.tree(new String(bytes,StandardCharsets.UTF_8));
                Instant challenged=Instant.parse(result.path("challenge_ts").asText());Instant now=Instant.now();
                if(!result.path("success").asBoolean()||!hostname.equalsIgnoreCase(result.path("hostname").asText())||!"register".equals(result.path("action").asText())||challenged.isBefore(now.minusSeconds(300))||challenged.isAfter(now.plusSeconds(30)))throw denied();
            }
        }catch(InterruptedException ex){Thread.currentThread().interrupt();throw denied();}catch(Exception ex){throw denied();}
    }
    private static String encode(String value){return URLEncoder.encode(Objects.toString(value,""),StandardCharsets.UTF_8);}
    private static ApiException denied(){return new ApiException(org.springframework.http.HttpStatus.BAD_REQUEST,"CHALLENGE_REQUIRED","请完成人机验证后重试；验证过期时请重新验证。");}
    @Scheduled(fixedDelay=600000)public void cleanup(){db.jdbc.update("delete from challenge_tokens where expires_at<UTC_TIMESTAMP(6) limit 5000");}
}
