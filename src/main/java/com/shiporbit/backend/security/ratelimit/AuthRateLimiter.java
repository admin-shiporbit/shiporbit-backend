package com.shiporbit.backend.security.ratelimit;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

@Component
public class AuthRateLimiter {

    public record Decision(boolean allowed, long retryAfterSeconds){
        static final Decision ALLOWED = new Decision(true,0);
    }

    private final Cache<String, AtomicInteger> counters = Caffeine.newBuilder()
            .expireAfterWrite(Duration.ofHours(2))
            .maximumSize(20_000)
            .build();
    private final Clock clock;

    @Autowired
    public AuthRateLimiter() {
        this(Clock.systemUTC());
    }

    AuthRateLimiter(Clock clock){
        this.clock = clock;
    }

    public Decision check(String name, String ip, AuthRateLimitProperties.Endpoint limit) {
        long nowSeconds = clock.instant().getEpochSecond();
        long minute = nowSeconds / 60;
        long hour = nowSeconds / 3600;

        int perMinute = increment(name + ":" + ip + ":m" + minute);
        int perHour = increment(name + ":" + ip + ":h" + hour);

        if (limit.perMinute() > 0 && perMinute > limit.perMinute()) {
            return new Decision(false, 60 - nowSeconds % 60);
        }

        if (limit.perHour() > 0 && perHour > limit.perHour()) {
            return new Decision(false, 3600 - nowSeconds % 3600);
        }
        return Decision.ALLOWED;
    }

    private int increment(String key) {
        return counters.get(key, k->new AtomicInteger()).incrementAndGet();
    }

}
