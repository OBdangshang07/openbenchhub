package io.openbenchhub.controlled;

import io.openbenchhub.common.Json;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** One bounded Responses call, without retries, redirects, hosted tools or automatic tool execution. */
@Component
public class ProviderClient {
    private final Json json; private final String base,key,provider; private final boolean enabled;
    private final HttpClient http=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).followRedirects(HttpClient.Redirect.NEVER).build();
    public ProviderClient(Json json,@Value("${app.provider.base-url:https://api.openai.com/v1}") String base,
        @Value("${app.provider.api-key:}") String key,@Value("${app.provider.name:openai}") String provider,@Value("${app.provider.enabled:false}") boolean enabled) {
        this.json=json;this.base=base.replaceAll("/+$","");this.key=key;this.provider=provider;this.enabled=enabled;
        URI uri=URI.create(base);
        if(uri.getHost()==null || uri.getUserInfo()!=null || uri.getQuery()!=null || uri.getFragment()!=null || (!uri.getScheme().equals("https") && !(uri.getScheme().equals("http") && java.util.Set.of("localhost","127.0.0.1").contains(uri.getHost())))) throw new IllegalStateException("Provider endpoint requires HTTPS or loopback HTTP");
    }
    public static class Failure extends RuntimeException {public final String code;public Failure(String code){super(code);this.code=code;}}
    public record Output(String text,String requestId,long inputTokens,long outputTokens) {}
    public boolean enabled() {return enabled && !key.isBlank();}
    public boolean supports(String name){return enabled() && provider.equals(name);}
    public long count(String model,String prompt) {return tokens(post("/responses/input_tokens",Map.of("model",model,"input",prompt)).path("input_tokens"));}
    public Output generate(String model,String prompt,int maxTokens) {
        var r=post("/responses",Map.of("model",model,"input",prompt,"max_output_tokens",maxTokens,"store",false,"service_tier","default"));
        if(!r.path("status").asText().equals("completed")) throw new Failure("INCOMPLETE_RESPONSE");
        if(!r.path("model").asText().equals(model) || !r.path("service_tier").asText().equals("default")) throw new Failure("PROVIDER_CONDITION_MISMATCH");
        long in=tokens(r.path("usage").path("input_tokens")),out=tokens(r.path("usage").path("output_tokens"));
        if(tokens(r.path("usage").path("total_tokens"))!=in+out || out>maxTokens) throw new Failure("INVALID_USAGE");
        StringBuilder text=new StringBuilder();
        for(var item:r.path("output")) {
            String type=item.path("type").asText();
            if(type.equals("reasoning")) continue;
            if(!type.equals("message") || !item.path("role").asText().equals("assistant")) throw new Failure("UNSUPPORTED_OUTPUT");
            for(var part:item.path("content")) {
                if(!part.path("type").asText().equals("output_text")) throw new Failure("REFUSED_OR_UNSUPPORTED_OUTPUT");
                text.append(part.path("text").asText());
            }
        }
        if(text.isEmpty() || text.length()>200000 || r.path("id").asText().isBlank() || r.path("id").asText().length()>200) throw new Failure("INVALID_OUTPUT");
        return new Output(text.toString(),r.path("id").asText(),in,out);
    }
    private com.fasterxml.jackson.databind.JsonNode post(String path,Object body) {
        if(!enabled()) throw new Failure("PROVIDER_NOT_CONFIGURED");
        try {
            var request=HttpRequest.newBuilder(URI.create(base+path)).timeout(Duration.ofSeconds(60)).header("Authorization","Bearer "+key).header("Content-Type","application/json").POST(HttpRequest.BodyPublishers.ofString(json.write(body))).build();
            var bodySubscriber=new LimitedBody();
            var future=http.sendAsync(request,info->bodySubscriber);
            HttpResponse<byte[]> response;
            try { response=future.get(65,java.util.concurrent.TimeUnit.SECONDS); }
            catch(Exception ex){future.cancel(true);bodySubscriber.cancel();throw ex;}
            if(response.statusCode()!=200) throw new Failure(response.statusCode()==429?"PROVIDER_RATE_LIMIT":"PROVIDER_HTTP_ERROR");
            return json.tree(new String(response.body(),java.nio.charset.StandardCharsets.UTF_8));
        } catch(Failure ex){throw ex;}catch(InterruptedException ex){Thread.currentThread().interrupt();throw new Failure("PROVIDER_INTERRUPTED");}catch(Exception ex){throw new Failure("PROVIDER_UNCERTAIN");}
    }
    private static class LimitedBody implements HttpResponse.BodySubscriber<byte[]> {
        private final java.util.concurrent.CompletableFuture<byte[]> result=new java.util.concurrent.CompletableFuture<>();
        private final java.io.ByteArrayOutputStream bytes=new java.io.ByteArrayOutputStream();
        private volatile java.util.concurrent.Flow.Subscription subscription;
        public java.util.concurrent.CompletionStage<byte[]> getBody(){return result;}
        public void onSubscribe(java.util.concurrent.Flow.Subscription s){subscription=s;s.request(1);}
        public void onNext(java.util.List<java.nio.ByteBuffer> items){
            for(var item:items){if(bytes.size()+item.remaining()>2*1024*1024){cancel();result.completeExceptionally(new Failure("PROVIDER_RESPONSE_LIMIT"));return;}byte[] part=new byte[item.remaining()];item.get(part);bytes.writeBytes(part);}
            subscription.request(1);
        }
        public void onError(Throwable error){result.completeExceptionally(error);}
        public void onComplete(){result.complete(bytes.toByteArray());}
        void cancel(){var s=subscription;if(s!=null)s.cancel();}
    }
    private long tokens(com.fasterxml.jackson.databind.JsonNode n) {if(!n.isIntegralNumber() || !n.canConvertToLong() || n.asLong()<0 || n.asLong()>100000000) throw new Failure("INVALID_USAGE");return n.asLong();}
}
