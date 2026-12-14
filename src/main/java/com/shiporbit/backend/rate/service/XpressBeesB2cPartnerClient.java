package com.shiporbit.backend.rate.service;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.shiporbit.backend.error.ErrorCode;
import com.shiporbit.backend.exception.PartnerApiException;
import com.shiporbit.backend.logging.Flow;
import com.shiporbit.backend.rate.auth.CachingTokenProvider;
import com.shiporbit.backend.rate.auth.XpressBeesTokenProvider;
import com.shiporbit.backend.rate.dto.request.RequestParamRecord;
import com.shiporbit.backend.rate.dto.response.RateResponse;
import com.shiporbit.backend.rate.routing.XpressBeesB2cConfigProperties;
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

import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * XpressBees B2C live client (partner 14, registered in LivePartnerQuoteProvider as "xpressbees").
 * <p>
 * Quoted for every weight as service "B2C", next to the XB-B2B rate card (V16) as service "B2B_SURFACE": both are
 * shown separately (2026-11-17), so this client does not replace the rate card (replacesRateCards() = false).
 * <p>
 * One API does both jobs: POST /api/courier/serviceability returns the serviceable services with prices.
 * checkServiceability() and getRate() run back to back for the same request, so the answer is kept for
 * 2 minutes per request body and the partner is called once per quote.
 */
@Component
public class XpressBeesB2cPartnerClient implements DeliveryPartnerClient {

    private static final Logger LOGGER = LoggerFactory.getLogger(XpressBeesB2cPartnerClient.class);
    private static final Duration ANSWER_TTL = Duration.ofMinutes(2);

    private final RestClient xpressbeesClient;
    private final XpressBeesB2cConfigProperties props;
    private final CachingTokenProvider tokenProvider;
    private final Cache<Map<String, Object>, Object> answers = Caffeine.newBuilder()
            .expireAfterWrite(ANSWER_TTL)
            .maximumSize(1_000)
            .build();

    public XpressBeesB2cPartnerClient(RestClient xpressbeesClient, XpressBeesB2cConfigProperties props,
                                      XpressBeesTokenProvider tokenFetcher) {
        this.xpressbeesClient = xpressbeesClient;
        this.props = props;
        this.tokenProvider = new CachingTokenProvider(tokenFetcher);
    }

    @Override
    public String partnerCode() {
        return "xpressbees";
    }

    @Override
    public String partnerName() {
        return "XpressBees";
    }

    @Override
    public String serviceCode() {
        return "B2C";
    }

    @Override
    public boolean replacesRateCards() {
        return false;
    }

    @Override
    public boolean isServiceable(RequestParamRecord request) {
        return checkServiceability(request).status() != Serviceability.Status.NOT_SERVICEABLE;
    }

    @Override
    public Serviceability checkServiceability(RequestParamRecord request) {
        if (!props.configured()) {
            return Serviceability.unknown(ErrorCode.PARTNER_NOT_CONFIGURED,
                    "XpressBees credentials not set (XPRESSBEES_USERNAME / XPRESSBEES_PASSWORD)");
        }
        Flow.step(LOGGER, "XpressBees: courier serviceability {} -> {}", request.sourcePinCode(), request.destinationPinCode());
        Object response;
        try {
            response = answer(request);
        } catch (PartnerApiException e) {
            LOGGER.warn("XpressBees serviceability failed: {}", e.getMessage());
            return Serviceability.unknown(e.errorCode(), "XpressBees serviceability failed: " + e.getMessage());
        }
        return XpressBeesB2cResponseParser.serviceability(response, request.sourcePinCode(), request.destinationPinCode());
    }

    /** Every XpressBees option for the lane (0.5 / 1 / 2 / 5 / 10 kg, wallet, air ...), each shown separately. */
    @Override
    public List<RateOption> getRates(RequestParamRecord request) {
        if (!props.configured()) {
            throw new PartnerApiException(ErrorCode.PARTNER_NOT_CONFIGURED, "XpressBees credentials not set", null,
                    HttpStatus.SERVICE_UNAVAILABLE.value());
        }
        Flow.step(LOGGER, "XpressBees: all options {} -> {}", request.sourcePinCode(), request.destinationPinCode());
        List<RateOption> options = XpressBeesB2cResponseParser.options(answer(request), partnerCode(), partnerName(), props.includedGstPercent());
        if (options.isEmpty()) {
            throw new PartnerApiException(ErrorCode.PARTNER_BAD_RESPONSE, "XpressBees: no priced option in response", null,
                    HttpStatus.BAD_GATEWAY.value());
        }
        return options;
    }

    @Override
    public RateResponse getRate(RequestParamRecord request) {
        if (!props.configured()) {
            throw new PartnerApiException(ErrorCode.PARTNER_NOT_CONFIGURED, "XpressBees credentials not set", null,
                    HttpStatus.SERVICE_UNAVAILABLE.value());
        }
        Flow.step(LOGGER, "XpressBees: rate {} -> {}", request.sourcePinCode(), request.destinationPinCode());
        RateResponse rate = XpressBeesB2cResponseParser.rate(answer(request), partnerCode(), partnerName(), props.includedGstPercent());
        LOGGER.debug("XpressBees rate fetched: finalFreight={}", rate.finalFreight());
        return rate;
    }

    /** Cached answer for this request body, else one API call. Errors are not cached. */
    private Object answer(RequestParamRecord request) {
        Map<String, Object> body = XpressBeesB2cResponseParser.requestBody(request);
        Object cached = answers.getIfPresent(body);
        if (cached != null) {
            LOGGER.debug("XpressBees: reusing answer for {}", body);
            return cached;
        }
        Object response = call(body);
        answers.put(body, response);
        return response;
    }

    private Object call(Map<String, Object> body) {
        String token = tokenProvider.getValidToken().get("token");
        LOGGER.debug("Outgoing XpressBees serviceability request:\n{}", CurlLogger.toCurl("POST", props.routerUrl() + props.rateEndpoint(),
                Map.of("Content-Type", "application/json", "Authorization", "Bearer <token>"), body));
        Object response;
        try {
            response = xpressbeesClient.post()
                    .uri(props.rateEndpoint())
                    .contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.APPLICATION_JSON)
                    .header("Authorization", "Bearer " + token)
                    .body(body)
                    .retrieve()
                    .body(Object.class);
        } catch (HttpStatusCodeException e) {
            throw PartnerApiException.from(e, "XpressBees");
        } catch (RestClientException e) {
            throw new PartnerApiException("Unable to connect to XpressBees serviceability API", e, HttpStatus.BAD_GATEWAY.value());
        }
        LOGGER.debug("XpressBees serviceability response: {}", response);
        if (response == null) {
            throw new PartnerApiException(ErrorCode.PARTNER_BAD_RESPONSE, "XpressBees: empty response", null,
                    HttpStatus.BAD_GATEWAY.value());
        }
        return response;
    }
}
