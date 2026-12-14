package com.shiporbit.backend.rate.service;

import com.shiporbit.backend.error.ErrorCode;
import com.shiporbit.backend.exception.PartnerApiException;
import com.shiporbit.backend.logging.Flow;
import com.shiporbit.backend.rate.auth.CachingTokenProvider;
import com.shiporbit.backend.rate.auth.TciTokenFetcher;
import com.shiporbit.backend.rate.dto.request.RequestParamRecord;
import com.shiporbit.backend.rate.dto.response.RateResponse;
import com.shiporbit.backend.rate.routing.TciConfigProperties;
import com.shiporbit.backend.rate.serviceability.Serviceability;
import com.shiporbit.backend.rate.serviceability.ServiceabilityCache;
import com.shiporbit.backend.rate.util.CurlLogger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.util.Map;

/**
 * TCI Express live client (partner 9, registered in LivePartnerQuoteProvider as "tci").
 * <ol>
 *   <li>Serviceability: GET /v1/Consignment/PincodeServiceable?Pincode= for origin and destination (cached 12 h per pincode).</li>
 *   <li>Rate: POST /v1/Consignment/ShippingCostProcessOnMode (Bearer token from TciTokenFetcher, cached until JWT exp).</li>
 * </ol>
 * Transit time (TransitTimeProcessOnPincode), tracking and order creation are not used for rates.
 */
@Component
public class TciPartnerClient implements DeliveryPartnerClient {

    private static final Logger LOGGER = LoggerFactory.getLogger(TciPartnerClient.class);

    private final RestClient tciClient;
    private final TciConfigProperties props;
    private final CachingTokenProvider tokenProvider;
    private final ServiceabilityCache serviceabilityCache;

    public TciPartnerClient(RestClient tciClient, TciConfigProperties props, TciTokenFetcher tokenFetcher,
                            ServiceabilityCache serviceabilityCache) {
        this.tciClient = tciClient;
        this.props = props;
        this.tokenProvider = new CachingTokenProvider(tokenFetcher);
        this.serviceabilityCache = serviceabilityCache;
    }

    @Override
    public String partnerCode() {
        return "tci";
    }

    @Override
    public String partnerName() {
        return "TCI Express";
    }

    @Override
    public boolean isServiceable(RequestParamRecord request) {
        return checkServiceability(request).status() != Serviceability.Status.NOT_SERVICEABLE;
    }

    @Override
    public Serviceability checkServiceability(RequestParamRecord request) {
        if (!props.configured()) {
            return Serviceability.unknown(ErrorCode.PARTNER_NOT_CONFIGURED, "TCI credentials not set (TCI_USERNAME / TCI_PASSWORD)");
        }
        Flow.step(LOGGER, "TCI: serviceability for origin and destination");
        return Serviceability.both(pin(request.sourcePinCode()), pin(request.destinationPinCode()));
    }

    /** One pincode, cached 12 h (definite answers only). */
    private Serviceability pin(String pin) {
        return serviceabilityCache.get("tci:pin:" + pin, () -> {
            Object response;
            try {
                String token = tokenProvider.getValidToken().get("token");
                response = tciClient.get()
                        .uri(props.serviceabilityEndpoint(), pin)
                        .accept(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer " + token)
                        .retrieve()
                        .body(Object.class);
            } catch (HttpStatusCodeException e) {
                LOGGER.warn("TCI serviceability {} for {}: {}", e.getStatusCode(), pin, e.getResponseBodyAsString());
                return Serviceability.unknown(Serviceability.codeForHttp(e.getStatusCode().value()),
                        "TCI serviceability HTTP " + e.getStatusCode().value());
            } catch (RuntimeException e) {
                LOGGER.warn("TCI serviceability failed for {}: {}", pin, e.getMessage());
                return Serviceability.unknown(e instanceof PartnerApiException pae ? pae.errorCode() : PartnerApiException.codeForCause(e),
                        "TCI serviceability failed: " + e.getMessage());
            }
            LOGGER.debug("TCI serviceability response for {}: {}", pin, response);
            return TciResponseParser.pin(response, pin);
        });
    }

    @Override
    public RateResponse getRate(RequestParamRecord request) {
        if (!props.configured()) {
            throw new PartnerApiException(ErrorCode.PARTNER_NOT_CONFIGURED, "TCI credentials not set", null,
                    HttpStatus.SERVICE_UNAVAILABLE.value());
        }
        Flow.step(LOGGER, "TCI: shipping cost API {} -> {}", request.sourcePinCode(), request.destinationPinCode());
        String token = tokenProvider.getValidToken().get("token");
        Map<String, Object> body = TciResponseParser.shippingCostBody(request, props.grams(), props.volumetricDivisor(), props.fodFlag());
        LOGGER.debug("Outgoing TCI shipping cost request:\n{}", CurlLogger.toCurl("POST", props.routerUrl() + props.rateEndpoint(),
                Map.of("Content-Type", "application/json", "Authorization", "Bearer <token>"), body));

        Object response;
        try {
            response = tciClient.post()
                    .uri(props.rateEndpoint())
                    .contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.APPLICATION_JSON)
                    .header("Authorization", "Bearer " + token)
                    .body(body)
                    .retrieve()
                    .body(Object.class);
        } catch (HttpStatusCodeException e) {
            throw PartnerApiException.from(e, "TCI");
        } catch (RestClientException e) {
            throw new PartnerApiException("Unable to connect to TCI shipping cost API", e, HttpStatus.BAD_GATEWAY.value());
        }
        LOGGER.debug("TCI shipping cost response: {}", response);
        RateResponse rate = TciResponseParser.shippingCost(response, partnerCode(), partnerName());
        LOGGER.debug("TCI rate fetched: finalFreight={}", rate.finalFreight());
        return rate;
    }
}
