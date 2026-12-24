package com.shiporbit.backend.security.ratelimit;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.Map;

import static org.apache.naming.SelectorContext.prefix;

@ConfigurationProperties(prefix="auth.rate-limit")
public record AuthRateLimitProperties(boolean enabled, String proxyKey, Map<String,Endpoint> endpoints) {
    public record Endpoint(String path, int perMinute, int perHour) {}

    public AuthRateLimitProperties{
        proxyKey= proxyKey == null ? "" :proxyKey.trim();
        endpoints= endpoints==null? Map.of(): Map.copyOf(endpoints);
    }

    public boolean hasProxyKey(){
        return !proxyKey.isEmpty();
    }
}
