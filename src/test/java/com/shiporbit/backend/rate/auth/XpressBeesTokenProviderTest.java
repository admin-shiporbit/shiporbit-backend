package com.shiporbit.backend.rate.auth;

import com.shiporbit.backend.exception.PartnerApiException;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class XpressBeesTokenProviderTest {

    private static final Instant NOW = Instant.parse("2026-11-14T05:00:00Z");
    private static final Duration TTL = Duration.ofMinutes(60);

    @Test
    void opaqueTokenUsesFallbackTtlMinusMargin() {
        TokenResult t = XpressBeesTokenProvider.toTokenResult(Map.of("status", true, "data", "abc123"), NOW, TTL);
        assertEquals("abc123", t.token().get("token"));
        assertEquals(NOW.plus(TTL).minus(Duration.ofMinutes(2)), t.expiresAt());
    }

    @Test
    void expiresInWins() {
        TokenResult t = XpressBeesTokenProvider.toTokenResult(Map.of("status", true, "data", "abc", "expires_in", "3600"), NOW, TTL);
        assertEquals(NOW.plusSeconds(3600).minus(Duration.ofMinutes(2)), t.expiresAt());
    }

    @Test
    void jwtExpClaimUsedWhenNoExpiresIn() {
        long exp = NOW.plusSeconds(7200).getEpochSecond();
        String jwt = "eyJhbGciOiJIUzI1NiJ9." + Base64.getUrlEncoder().withoutPadding()
                .encodeToString(("{\"exp\":" + exp + "}").getBytes(StandardCharsets.UTF_8)) + ".sig";
        TokenResult t = XpressBeesTokenProvider.toTokenResult(Map.of("status", true, "data", jwt), NOW, TTL);
        assertEquals(Instant.ofEpochSecond(exp).minus(Duration.ofMinutes(2)), t.expiresAt());
    }

    @Test
    void notAJwt() {
        assertNull(XpressBeesTokenProvider.jwtExpiry("abc.%%%.def"));
        assertNull(XpressBeesTokenProvider.jwtExpiry("plain"));
    }

    @Test
    void failedLoginThrows() {
        assertThrows(PartnerApiException.class, () -> XpressBeesTokenProvider.toTokenResult(
                Map.of("status", false, "message", "Invalid credentials"), NOW, TTL));
        assertThrows(PartnerApiException.class, () -> XpressBeesTokenProvider.toTokenResult(Map.of("status", true), NOW, TTL));
        assertThrows(PartnerApiException.class, () -> XpressBeesTokenProvider.toTokenResult(null, NOW, TTL));
    }
}
