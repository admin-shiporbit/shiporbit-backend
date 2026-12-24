package com.shiporbit.backend.security.ratelimit;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** TECH-10 (unit): only configured auth paths are limited; over the limit -> 429 SO-AUTH-006 + Retry-After. */
class AuthRateLimitFilterTest {

    private static AuthRateLimitFilter filter(boolean enabled) {
        AuthRateLimitProperties properties = new AuthRateLimitProperties(enabled, "",
                Map.of("login", new AuthRateLimitProperties.Endpoint("/api/v1/auth/login", 2, 100)));
        AuthRateLimiter limiter = new AuthRateLimiter(new AuthRateLimiterTest.MutableClock(Instant.parse("2026-12-24T10:00:30Z")));
        return new AuthRateLimitFilter(properties, new ClientIpResolver(properties), limiter, new ObjectMapper());
    }

    /** response + whether the request went on to the next filter / controller. */
    private record Result(MockHttpServletResponse response, boolean chainCalled) {
        int status() { return response.getStatus(); }
    }

    private static Result call(AuthRateLimitFilter filter, String path) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", path);
        request.setRequestURI(path);
        request.setRemoteAddr("1.2.3.4");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();
        filter.doFilter(request, response, chain);
        return new Result(response, chain.getRequest() != null);
    }

    @Test
    void thirdLoginInAMinuteGets429() throws Exception {
        AuthRateLimitFilter filter = filter(true);
        assertTrue(call(filter, "/api/v1/auth/login").chainCalled());
        assertTrue(call(filter, "/api/v1/auth/login").chainCalled());
        Result blocked = call(filter, "/api/v1/auth/login");
        assertEquals(429, blocked.status());
        assertFalse(blocked.chainCalled());   // controller never reached
        assertEquals("30", blocked.response().getHeader("Retry-After"));
        assertTrue(blocked.response().getContentAsString().contains("\"code\":\"SO-AUTH-006\""));
    }

    @Test
    void trailingSlashCannotSkipTheLimit() throws Exception {
        AuthRateLimitFilter filter = filter(true);
        call(filter, "/api/v1/auth/login");
        call(filter, "/api/v1/auth/login/");
        assertEquals(429, call(filter, "/api/v1/auth/login/").status());
    }

    @Test
    void otherPathsAndDisabledFilterAreNeverLimited() throws Exception {
        AuthRateLimitFilter filter = filter(true);
        for (int i = 0; i < 10; i++) assertTrue(call(filter, "/api/v1/rates/compare").chainCalled());
        AuthRateLimitFilter off = filter(false);
        for (int i = 0; i < 10; i++) assertTrue(call(off, "/api/v1/auth/login").chainCalled());
    }

    @Test
    void allowedRequestHasNoRetryAfter() throws Exception {
        Result ok = call(filter(true), "/api/v1/auth/login");
        assertTrue(ok.chainCalled());
        assertNull(ok.response().getHeader("Retry-After"));
    }
}
