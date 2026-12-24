package com.shiporbit.backend.security.ratelimit;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** TECH-10 (unit): X-Client-IP is trusted only with the right X-Proxy-Key. */
class ClientIpResolverTest {

    private static MockHttpServletRequest request(String proxyKey, String clientIp) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/auth/login");
        request.setRemoteAddr("10.0.0.1");
        if (proxyKey != null) request.addHeader("X-Proxy-Key", proxyKey);
        if (clientIp != null) request.addHeader("X-Client-IP", clientIp);
        return request;
    }

    private static ClientIpResolver resolver(String key) {
        return new ClientIpResolver(new AuthRateLimitProperties(true, key, Map.of()));
    }

    @Test
    void usesClientIpWithMatchingKey() {
        assertEquals("203.0.113.7", resolver("secret").resolve(request("secret", "203.0.113.7")));
        assertEquals("2001:db8::1", resolver("secret").resolve(request("secret", "2001:db8::1")));
    }

    @Test
    void ignoresClientIpWithWrongOrMissingKey() {
        assertEquals("10.0.0.1", resolver("secret").resolve(request("wrong", "203.0.113.7")));
        assertEquals("10.0.0.1", resolver("secret").resolve(request(null, "203.0.113.7")));
    }

    @Test
    void noKeyConfiguredMeansHeadersAreNeverTrusted() {
        assertEquals("10.0.0.1", resolver("").resolve(request("", "203.0.113.7")));   // empty key must not "match"
        assertEquals("10.0.0.1", resolver(null).resolve(request("", "203.0.113.7")));
    }

    @Test
    void rejectsJunkClientIp() {
        assertEquals("10.0.0.1", resolver("secret").resolve(request("secret", "not an ip; drop table")));
        assertEquals("10.0.0.1", resolver("secret").resolve(request("secret", "1".repeat(100))));
    }
}
