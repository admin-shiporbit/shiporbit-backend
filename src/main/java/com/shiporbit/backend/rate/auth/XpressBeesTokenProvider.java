package com.shiporbit.backend.rate.auth;

import com.shiporbit.backend.error.ErrorCode;
import com.shiporbit.backend.exception.PartnerApiException;
import com.shiporbit.backend.rate.routing.XpressBeesB2cConfigProperties;
import com.shiporbit.backend.rate.util.CurlLogger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * XpressBees B2C login: POST {router}/api/users/login with {email, password} -> {status: true, data: "<token>"}.
 * Wrapped by XpressBeesB2cPartnerClient's CachingTokenProvider.
 * <p>
 * Expiry, first match wins: expires_in (seconds) in the answer, the token's JWT "exp" claim, else
 * rate-aggregator.xpressbees-b2c.token-ttl-minutes (default 60). Token lifetime is not documented by XpressBees.
 */
@Component
public class XpressBeesTokenProvider implements TokenFetcher {

    private static final Logger LOGGER = LoggerFactory.getLogger(XpressBeesTokenProvider.class);
    /** Renew this much before expiry so no call goes out with a token about to die. */
    private static final Duration EXPIRY_MARGIN = Duration.ofMinutes(2);
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private final RestClient xpressbeesClient;
    private final XpressBeesB2cConfigProperties props;

    public XpressBeesTokenProvider(RestClient xpressbeesClient, XpressBeesB2cConfigProperties props) {
        this.xpressbeesClient = xpressbeesClient;
        this.props = props;
    }

    @Override
    public TokenResult fetch() {
        if (!props.configured()) {
            throw new PartnerApiException(ErrorCode.PARTNER_NOT_CONFIGURED,
                    "XpressBees credentials not set (XPRESSBEES_USERNAME / XPRESSBEES_PASSWORD)", null,
                    HttpStatus.SERVICE_UNAVAILABLE.value());
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("email", props.username());
        body.put("password", props.password());
        LOGGER.debug("XpressBees login request:\n{}", CurlLogger.toCurl("POST", props.routerUrl() + props.loginEndpoint(),
                Map.of("Content-Type", "application/json"), CurlLogger.redact(body, "email", "password")));

        Map<?, ?> response;
        try {
            response = xpressbeesClient.post()
                    .uri(props.loginEndpoint())
                    .contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(Map.class);
        } catch (HttpStatusCodeException e) {
            throw PartnerApiException.from(e, "XpressBees login");
        } catch (RestClientException e) {
            throw new PartnerApiException("Unable to connect to XpressBees login API", e, HttpStatus.BAD_GATEWAY.value());
        }
        return toTokenResult(response, Instant.now(), Duration.ofMinutes(props.tokenTtlMinutes()));
    }

    /** Login answer -> token map {"token": data} + expiry. Package-visible for tests. */
    static TokenResult toTokenResult(Map<?, ?> response, Instant now, Duration fallbackTtl) {
        Object status = response == null ? null : response.get("status");
        Object token = response == null ? null : response.get("data");
        if (Boolean.FALSE.equals(status) || !(token instanceof String t) || t.isBlank()) {
            Object message = response == null ? null : response.get("message");
            throw new PartnerApiException(ErrorCode.PARTNER_AUTH_FAILED,
                    "XpressBees login: no token in response" + (message == null ? "" : " (" + message + ")"), null,
                    HttpStatus.BAD_GATEWAY.value());
        }
        Instant expiresAt = expiresIn(response.get("expires_in"), now);
        if (expiresAt == null) {
            expiresAt = jwtExpiry(t);
        }
        if (expiresAt == null) {
            expiresAt = now.plus(fallbackTtl);
        }
        expiresAt = expiresAt.minus(EXPIRY_MARGIN);
        LOGGER.debug("XpressBees token received, valid until {}", expiresAt);
        return new TokenResult(Map.of("token", t), expiresAt);
    }

    private static Instant expiresIn(Object v, Instant now) {
        if (v instanceof Number n && n.longValue() > 0) {
            return now.plusSeconds(n.longValue());
        }
        if (v instanceof String s && s.trim().matches("\\d+")) {
            return now.plusSeconds(Long.parseLong(s.trim()));
        }
        return null;
    }

    /** "exp" claim (epoch seconds) of a JWT, or null when the token is not a readable JWT. Signature is not checked. */
    static Instant jwtExpiry(String token) {
        String[] parts = token.split("\\.");
        if (parts.length != 3) {
            return null;
        }
        try {
            byte[] json = Base64.getUrlDecoder().decode(parts[1]);
            Object exp = OBJECT_MAPPER.readValue(new String(json, StandardCharsets.UTF_8), Map.class).get("exp");
            return exp instanceof Number n ? Instant.ofEpochSecond(n.longValue()) : null;
        } catch (IllegalArgumentException | tools.jackson.core.JacksonException e) {
            LOGGER.debug("XpressBees token is not a readable JWT: {}", e.getMessage());
            return null;
        }
    }
}
