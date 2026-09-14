package io.openbenchhub.auth;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import io.openbenchhub.common.ApiException;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

@Component
public class RequestLimits {
    private final Cache<String, AtomicInteger> counters = Caffeine.newBuilder()
        .maximumSize(100_000).expireAfterWrite(Duration.ofMinutes(15)).build();
    public void check(String key, int limit) {
        if (counters.get(key, ignored -> new AtomicInteger()).incrementAndGet() > limit)
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED", "Too many requests; retry after 15 minutes");
    }
}
