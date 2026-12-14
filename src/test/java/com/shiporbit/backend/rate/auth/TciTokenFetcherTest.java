package com.shiporbit.backend.rate.auth;

import com.shiporbit.backend.exception.PartnerApiException;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** The login response format is not documented by TCI: plain JWT and JSON are both accepted. */
class TciTokenFetcherTest {

    private static String jwt(long exp) {
        Base64.Encoder enc = Base64.getUrlEncoder().withoutPadding();
        return enc.encodeToString("{\"alg\":\"HS256\"}".getBytes(StandardCharsets.UTF_8)) + "."
                + enc.encodeToString(("{\"unique_name\":\"X\",\"exp\":" + exp + "}").getBytes(StandardCharsets.UTF_8)) + ".sig";
    }

    @Test
    void plainTextJwtExpiryFromClaimFiveMinutesEarly() {
        Instant now = Instant.ofEpochSecond(1_787_832_984L);
        String token = jwt(1_787_919_384L);                       // exp - iat = 24 h, as in TCI's sample
        TokenResult t = TciTokenFetcher.toTokenResult(token, now);
        assertEquals(token, t.token().get("token"));
        assertEquals(Instant.ofEpochSecond(1_787_919_384L - 300), t.expiresAt());
    }

    @Test
    void jsonAndQuotedForms() {
        String token = jwt(1_787_919_384L);
        Instant now = Instant.ofEpochSecond(1_787_832_984L);
        assertEquals(token, TciTokenFetcher.toTokenResult("{\"token\":\"" + token + "\"}", now).token().get("token"));
        assertEquals(token, TciTokenFetcher.toTokenResult("{\"data\":{\"accessToken\":\"" + token + "\"}}", now).token().get("token"));
        assertEquals(token, TciTokenFetcher.toTokenResult("\"" + token + "\"", now).token().get("token"));
    }

    @Test
    void noTokenFails() {
        assertThrows(PartnerApiException.class, () -> TciTokenFetcher.toTokenResult("{\"message\":\"Invalid user\"}", Instant.now()));
        assertThrows(PartnerApiException.class, () -> TciTokenFetcher.toTokenResult(null, Instant.now()));
    }
}
