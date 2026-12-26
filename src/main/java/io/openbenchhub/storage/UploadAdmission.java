package io.openbenchhub.storage;

import io.openbenchhub.auth.Actor;
import io.openbenchhub.common.ApiException;
import jakarta.servlet.http.HttpServletRequest;
import java.util.concurrent.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/** Admission runs before multipart parsing; rejected uploads never occupy the temporary spool. */
@Component
public class UploadAdmission {
    private final Semaphore slots;private final ConcurrentHashMap<String,Boolean> owners=new ConcurrentHashMap<>();
    private final Semaphore authSlots=new Semaphore(4,true);
    public UploadAdmission(@Value("${app.security.concurrent-uploads:2}")int maximum){if(maximum<1||maximum>16)throw new IllegalArgumentException("Invalid upload concurrency");slots=new Semaphore(maximum,true);}
    public interface Lease extends AutoCloseable {void close();}
    public Lease acquire(Actor actor,HttpServletRequest request){
        String path=request.getRequestURI();String type=request.getContentType();
        boolean file=path.equals("/api/v1/assets")&&request.getMethod().equals("POST");
        boolean part=path.matches("/api/v1/image-uploads/[^/]+/files/[0-9]+/parts/[0-9]+(/confirm)?")&&!request.getMethod().equals("GET");
        long maximum=file?51L*1024*1024:part?8L*1024*1024:type!=null&&type.startsWith("application/json")?2L*1024*1024:Long.MAX_VALUE;
        if(request.getContentLengthLong()>maximum)throw new ApiException(HttpStatus.PAYLOAD_TOO_LARGE,"REQUEST_TOO_LARGE","请求内容超过容量限制。");
        boolean login=request.getMethod().equals("POST")&&java.util.Set.of("/api/v1/auth/login","/api/v1/auth/browser/login","/api/v1/auth/register","/api/v1/auth/browser/register").contains(path);
        if(login){if(!authSlots.tryAcquire())throw ApiException.rateLimited(2);return ()->authSlots.release();}
        if(!file&&!part)return ()->{};
        if(actor==null)throw new ApiException(HttpStatus.UNAUTHORIZED,"UNAUTHENTICATED","请先登录再上传。");
        if(owners.putIfAbsent(actor.id(),true)!=null)throw ApiException.rateLimited(2);
        if(!slots.tryAcquire()){owners.remove(actor.id());throw ApiException.rateLimited(2);}
        return ()->{owners.remove(actor.id());slots.release();};
    }
}
