package com.shiporbit.backend.rate.service;

import com.shiporbit.backend.logging.Flow;
import com.shiporbit.backend.rate.dto.request.RequestParamRecord;
import com.shiporbit.backend.rate.dto.response.RateResponse;
import com.shiporbit.backend.rate.serviceability.Serviceability;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Delhivery B2C live client (express-parcel APIs), any weight. Partner 1, registered in LivePartnerQuoteProvider as
 * "delhivery-b2c" next to DelhiveryPartnerClient (B2B / LTL): both are quoted and shown separately (2026-11-17).
 * Thin adapter over DelhiveryB2cRateClient (pin-codes API for serviceability, invoice-charges API for the rate).
 */
@Component
public class DelhiveryB2cPartnerClient implements DeliveryPartnerClient {

    private static final Logger LOGGER = LoggerFactory.getLogger(DelhiveryB2cPartnerClient.class);

    private final DelhiveryB2cRateClient b2cRateClient;

    public DelhiveryB2cPartnerClient(DelhiveryB2cRateClient b2cRateClient) {
        this.b2cRateClient = b2cRateClient;
    }

    @Override
    public String partnerCode() {
        return "delhivery-b2c";
    }

    @Override
    public String partnerName() {
        return "Delhivery";
    }

    @Override
    public String serviceCode() {
        return "B2C";
    }

    @Override
    public boolean isServiceable(RequestParamRecord request) {
        return !checkServiceability(request).notServiceable();
    }

    @Override
    public Serviceability checkServiceability(RequestParamRecord request) {
        Flow.step(LOGGER, "Delhivery B2C: pin-codes API for origin and destination");
        return b2cRateClient.checkLane(request);
    }

    @Override
    public RateResponse getRate(RequestParamRecord request) {
        Flow.step(LOGGER, "Delhivery B2C: rate API ({} g) {} -> {}", request.weight(), request.sourcePinCode(),
                request.destinationPinCode());
        return b2cRateClient.getRate(request, partnerCode(), partnerName());
    }
}
