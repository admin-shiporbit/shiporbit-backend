package com.shiporbit.backend.rate.auth;

import tools.jackson.databind.ObjectMapper;
import com.shiporbit.backend.error.ErrorCode;
import com.shiporbit.backend.exception.PartnerApiException;
import com.shiporbit.backend.rate.routing.TciConfigProperties;
import com.shiporbit.backend.rate.util.CurlLogger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * TCI login: POST {router}/v1/Auth/login with {user, password} (header accept: text/plain).
 * The response format is not documented: it may be the JWT as plain text or JSON holding it. Both are handled.
 * Expiry is read from the JWT's "exp" claim (24 h in the document's samples), renewed 5 minutes early.
 * Wrapped by TciPartnerClient's CachingTokenProvider.
 */
@Component
public class TciTokenFetcher implements TokenFetcher {

    private static final Logger LOGGER = LoggerFactory.getLogger(TciTokenFetcher.class);
    private static final Duration EXPIRY_MARGIN = Duration.ofMinutes(5);
    /** Used only when the token has no readable "exp" claim. */
    private static final Duration FALLBACK_LIFETIME = Duration.ofHours(1);
    /** JSON keys that may hold the token (searched one level deep and in "data" / "result"). */
    private static final List<String> TOKEN_KEYS = List.of("token", "accessToken", "access_token", "jwt", "jwtToken", "authToken");
    private static final ObjectMapper JSON = new ObjectMapper();

    private final RestClient tciClient;
    private final TciConfigProperties props;

    public TciTokenFetcher(RestClient tciClient, TciConfigProperties props) {
        this.tciClient = tciClient;
        this.props = props;
    }

    @Override
    public TokenResult fetch() {
        if (!props.configured()) {
            throw new PartnerApiException(ErrorCode.PARTNER_NOT_CONFIGURED,
                    "TCI credentials not set (TCI_USERNAME / TCI_PASSWORD)", null, HttpStatus.SERVICE_UNAVAILABLE.value());
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("user", props.username());
        body.put("password", props.password());
        LOGGER.debug("TCI login request:\n{}", CurlLogger.toCurl("POST", props.routerUrl() + props.loginEndpoint(),
                Map.of("Content-Type", "application/json"), CurlLogger.redact(body, "user", "password")));
        String response;
        try {
            response = tciClient.post()
                    .uri(props.loginEndpoint())
                    .contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.TEXT_PLAIN, MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(String.class);
        } catch (HttpStatusCodeException e) {
            throw PartnerApiException.from(e, "TCI login");
        } catch (RestClientException e) {
            throw new PartnerApiException("Unable to connect to TCI login API", e, HttpStatus.BAD_GATEWAY.value());
        }
        return toTokenResult(response, Instant.now());
    }

    /** Login answer (plain JWT, quoted JWT or JSON) -> {"token": jwt} + expiry. Package-visible for tests. */
    static TokenResult toTokenResult(String response, Instant now) {
        String token = extractToken(response);
        if (token == null || token.isBlank()) {
            throw new PartnerApiException(ErrorCode.PARTNER_BAD_RESPONSE, "TCI login: no token in response", null,
                    HttpStatus.BAD_GATEWAY.value());
        }
        Instant exp = jwtExpiry(token);
        Instant expiresAt = exp != null ? exp.minus(EXPIRY_MARGIN) : now.plus(FALLBACK_LIFETIME);
        if (!expiresAt.isAfter(now)) {
            expiresAt = now.plus(Duration.ofMinutes(1));
        }
        LOGGER.debug("TCI token received, valid until {}{}", expiresAt, exp == null ? " (no exp claim, fallback)" : "");
        return new TokenResult(Map.of("token", token), expiresAt);
    }

    static String extractToken(String response) {
        if (response == null) {
            return null;
        }
        String s = response.trim();
        if (s.startsWith("{")) {
            try {
                Map<?, ?> m = JSON.readValue(s, Map.class);
                String t = tokenIn(m);
                if (t == null && m.get("data") instanceof Map<?, ?> d) t = tokenIn(d);
                if (t == null && m.get("result") instanceof Map<?, ?> r) t = tokenIn(r);
                if (t == null && m.get("data") instanceof String d && d.split("\\.").length == 3) t = d;
                return t;
            } catch (Exception e) {
                return null;
            }
        }
        if (s.startsWith("\"") && s.endsWith("\"") && s.length() > 1) {
            s = s.substring(1, s.length() - 1);
        }
        if (s.regionMatches(true, 0, "Bearer ", 0, 7)) {
            s = s.substring(7).trim();
        }
        return s.split("\\.").length == 3 ? s : null;
    }

    private static String tokenIn(Map<?, ?> m) {
        for (String key : TOKEN_KEYS) {
            if (m.get(key) instanceof String t && !t.isBlank()) {
                return t.trim();
            }
        }
        return null;
    }

    /** "exp" claim of a JWT (seconds since epoch), or null when unreadable. */
    static Instant jwtExpiry(String jwt) {
        try {
            String[] parts = jwt.split("\\.");
            if (parts.length != 3) return null;
            Map<?, ?> claims = JSON.readValue(new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8), Map.class);
            return claims.get("exp") instanceof Number n ? Instant.ofEpochSecond(n.longValue()) : null;
        } catch (Exception e) {
            return null;
        }
    }
}
