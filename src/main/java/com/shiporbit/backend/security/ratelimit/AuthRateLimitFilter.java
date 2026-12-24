package com.shiporbit.backend.security.ratelimit;

import com.shiporbit.backend.error.ErrorCode;
import com.shiporbit.backend.exception.ErrorResponse;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * TECH-10: per-IP limits on the auth endpoints in auth.rate-limit.endpoints. Over the limit -> 429 SO-AUTH-006
 * with Retry-After, before Spring Security and the controller run.
 * Order: after ForwardedHeaderFilter (HIGHEST_PRECEDENCE) so getRemoteAddr() is the real client IP behind Nginx,
 * before the Spring Security chain (-100).
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 100)
public class AuthRateLimitFilter extends OncePerRequestFilter {

    private static final Logger LOGGER = LoggerFactory.getLogger(AuthRateLimitFilter.class);

    private final AuthRateLimitProperties properties;
    private final ClientIpResolver clientIpResolver;
    private final AuthRateLimiter limiter;
    private final ObjectMapper objectMapper;
    private final Map<String, String> nameByPath = new HashMap<>();   // "/api/v1/auth/login" -> "login"

    public AuthRateLimitFilter(AuthRateLimitProperties properties, ClientIpResolver clientIpResolver,
                               AuthRateLimiter limiter, ObjectMapper objectMapper) {
        this.properties = properties;
        this.clientIpResolver = clientIpResolver;
        this.limiter = limiter;
        this.objectMapper = objectMapper;
        properties.endpoints().forEach((name, endpoint) -> nameByPath.put(endpoint.path(), name));
    }

    /** Skip everything that is not one of the configured auth paths (or when the feature is off). */
    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !properties.enabled() || !nameByPath.containsKey(path(request));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String name = nameByPath.get(path(request));
        String ip = clientIpResolver.resolve(request);
        AuthRateLimiter.Decision decision = limiter.check(name, ip, properties.endpoints().get(name));
        if (decision.allowed()) {
            chain.doFilter(request, response);
            return;
        }
        LOGGER.warn("Rate limit: {} blocked for {} (retry after {} s)", name, ip, decision.retryAfterSeconds());
        response.setStatus(429);
        response.setHeader("Retry-After", String.valueOf(decision.retryAfterSeconds()));
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        objectMapper.writeValue(response.getOutputStream(), ErrorResponse.of(UUID.randomUUID().toString(),
                ErrorCode.TOO_MANY_REQUESTS, "Too many requests. Please try again in " + decision.retryAfterSeconds() + " seconds."));
    }

    /** Request path without a trailing slash, so /login/ cannot skip the limit. */
    private static String path(HttpServletRequest request) {
        String uri = request.getRequestURI();
        return uri.length() > 1 && uri.endsWith("/") ? uri.substring(0, uri.length() - 1) : uri;
    }
}