package com.shiporbit.backend.rate.service;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.shiporbit.backend.error.ErrorCode;
import com.shiporbit.backend.exception.PartnerApiException;
import com.shiporbit.backend.logging.Flow;
import com.shiporbit.backend.rate.dto.request.RequestParamRecord;
import com.shiporbit.backend.rate.dto.response.RateResponse;
import com.shiporbit.backend.rate.routing.ShadowfaxConfigProperties;
import com.shiporbit.backend.rate.serviceability.Serviceability;
import com.shiporbit.backend.rate.util.CurlLogger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;

/**
 * Shadowfax B2C live client (partner 8, registered in LivePartnerQuoteProvider as "shadowfax").
 * <p>
 * Used only up to rate-aggregator.shadowfax.max-weight-kg chargeable weight (default 5 kg, inclusive) - see
 * liveMaxWeightKg() / liveLimitVolumetricDivisor(). Chargeable = max(dead, L x W x H x boxes / volumetric-divisor), the
 * same weight sent to the API. Heavier shipments are Shadowfax B2B, which is not built yet, so Shadowfax is not quoted.
 * <p>
 * POST /api/v1/clients/rate_calculator/ with "Authorization: Token {api-token}" (static token, no login).
 * There is no separate serviceability API: a priced answer means serviceable. checkServiceability() and getRate()
 * run back to back for the same request, so the answer is kept for 2 minutes per request body (one call per quote).
 * Replaces the SFX-2026-11 rate card (retired in V19).
 */
@Component
public class ShadowfaxPartnerClient implements DeliveryPartnerClient {

    private static final Logger LOGGER = LoggerFactory.getLogger(ShadowfaxPartnerClient.class);
    private static final Duration ANSWER_TTL = Duration.ofMinutes(2);

    private final RestClient shadowfaxClient;
    private final ShadowfaxConfigProperties props;
    private final Cache<Map<String, Object>, Object> answers = Caffeine.newBuilder()
            .expireAfterWrite(ANSWER_TTL)
            .maximumSize(1_000)
            .build();

    public ShadowfaxPartnerClient(RestClient shadowfaxClient, ShadowfaxConfigProperties props) {
        this.shadowfaxClient = shadowfaxClient;
        this.props = props;
    }

    @Override
    public String partnerCode() {
        return "shadowfax";
    }

    @Override
    public String partnerName() {
        return "Shadowfax";
    }

    @Override
    public Optional<BigDecimal> liveMaxWeightKg() {
        return Optional.of(props.maxWeightKg());
    }

    /** The 5 kg limit applies to chargeable weight, not dead weight. */
    @Override
    public Optional<BigDecimal> liveLimitVolumetricDivisor() {
        return Optional.of(props.volumetricDivisor());
    }

    @Override
    public boolean isServiceable(RequestParamRecord request) {
        return checkServiceability(request).status() != Serviceability.Status.NOT_SERVICEABLE;
    }

    @Override
    public Serviceability checkServiceability(RequestParamRecord request) {
        if (!props.configured()) {
            return Serviceability.unknown(ErrorCode.PARTNER_NOT_CONFIGURED, "Shadowfax API token not set (SHADOWFAX_API_TOKEN)");
        }
        Flow.step(LOGGER, "Shadowfax: rate calculator as serviceability check {} -> {}",
                request.sourcePinCode(), request.destinationPinCode());
        try {
            return ShadowfaxResponseParser.serviceability(answer(request));
        } catch (HttpStatusCodeException e) {
            LOGGER.warn("Shadowfax rate calculator {}: {}", e.getStatusCode(), e.getResponseBodyAsString());
            Serviceability no = ShadowfaxResponseParser.fromHttpError(e.getResponseBodyAsString());
            return no != null ? no : Serviceability.unknown(Serviceability.codeForHttp(e.getStatusCode().value()),
                    "Shadowfax rate calculator HTTP " + e.getStatusCode().value());
        } catch (PartnerApiException e) {
            LOGGER.warn("Shadowfax rate calculator failed: {}", e.getMessage());
            return Serviceability.unknown(e.errorCode(), "Shadowfax rate calculator failed: " + e.getMessage());
        }
    }

    @Override
    public RateResponse getRate(RequestParamRecord request) {
        if (!props.configured()) {
            throw new PartnerApiException(ErrorCode.PARTNER_NOT_CONFIGURED, "Shadowfax API token not set", null,
                    HttpStatus.SERVICE_UNAVAILABLE.value());
        }
        Flow.step(LOGGER, "Shadowfax: rate {} -> {}", request.sourcePinCode(), request.destinationPinCode());
        Object response;
        try {
            response = answer(request);
        } catch (HttpStatusCodeException e) {
            throw PartnerApiException.from(e, "Shadowfax");
        }
        RateResponse rate = ShadowfaxResponseParser.rate(response, partnerCode(), partnerName());
        LOGGER.debug("Shadowfax rate fetched: finalFreight={}", rate.finalFreight());
        return rate;
    }

    /** Cached answer for this request body, else one API call. Errors are not cached. HTTP errors are rethrown as is. */
    private Object answer(RequestParamRecord request) {
        Map<String, Object> body = ShadowfaxResponseParser.requestBody(request, props.forwardService(), props.volumetricDivisor());
        Object cached = answers.getIfPresent(body);
        if (cached != null) {
            LOGGER.debug("Shadowfax: reusing answer for {}", body);
            return cached;
        }
        LOGGER.debug("Outgoing Shadowfax rate request:\n{}", CurlLogger.toCurl("POST", props.routerUrl() + props.rateEndpoint(),
                Map.of("Content-Type", "application/json", "Authorization", "Token <token>"), body));
        Object response;
        try {
            response = shadowfaxClient.post()
                    .uri(props.rateEndpoint())
                    .contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.APPLICATION_JSON)
                    .header("Authorization", "Token " + props.apiToken())
                    .body(body)
                    .retrieve()
                    .body(Object.class);
        } catch (RestClientException e) {
            if (e instanceof HttpStatusCodeException http) {
                throw http;
            }
            throw new PartnerApiException("Unable to connect to Shadowfax rate API", e, HttpStatus.BAD_GATEWAY.value());
        }
        LOGGER.debug("Shadowfax rate response: {}", response);
        if (response == null) {
            throw new PartnerApiException(ErrorCode.PARTNER_BAD_RESPONSE, "Shadowfax: empty response", null,
                    HttpStatus.BAD_GATEWAY.value());
        }
        answers.put(body, response);
        return response;
    }
}
