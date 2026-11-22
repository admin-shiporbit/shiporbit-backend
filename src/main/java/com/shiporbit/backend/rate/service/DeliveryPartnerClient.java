package com.shiporbit.backend.rate.service;

import com.shiporbit.backend.error.ErrorCode;
import com.shiporbit.backend.rate.dto.request.RequestParamRecord;
import com.shiporbit.backend.rate.dto.response.RateResponse;
import com.shiporbit.backend.rate.entity.ServiceMode;
import com.shiporbit.backend.rate.serviceability.Serviceability;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

public interface DeliveryPartnerClient {
    String partnerCode();
    String partnerName();
    boolean isServiceable(RequestParamRecord request);
    RateResponse getRate(RequestParamRecord request);

    /**
     * Serviceability with a reason and an UNKNOWN state. Partners with a real serviceability API override
     * this (and make isServiceable() delegate to it); others keep the boolean isServiceable().
     */
    default Serviceability checkServiceability(RequestParamRecord request) {
        return isServiceable(request)
                ? Serviceability.yes("isServiceable() = true")
                : Serviceability.no(ErrorCode.NOT_SERVICEABLE, "Partner reports lane not serviceable");
    }

    /**
     * Live API weight limit: the client quotes only shipments whose limit weight is at most this (kg, inclusive);
     * heavier ones are priced from the partner's rate card. Empty = live API for every weight (rate cards never used).
     * Limit weight = total dead weight, or chargeable weight when liveLimitVolumetricDivisor() is set.
     */
    default Optional<BigDecimal> liveMaxWeightKg() {
        return Optional.empty();
    }

    /**
     * Set (cm3 per kg): liveMaxWeightKg() is checked against chargeable weight = max(total dead, total volume / divisor).
     * Empty: checked against total dead weight.
     */
    default Optional<BigDecimal> liveLimitVolumetricDivisor() {
        return Optional.empty();
    }

    /** Service code on this client's results (shown in the UI next to the partner name, e.g. B2C / B2B). */
    default String serviceCode() {
        return "LIVE_API";
    }

    /**
     * True: when this client quotes a request, the partner's rate cards are skipped (the API replaces them).
     * False: the API is an extra service and the partner's rate cards are still quoted (XpressBees B2C + B2B card).
     */
    default boolean replacesRateCards() {
        return true;
    }

    /** One priced option of a partner answer. name: partner's own option name (null = none), mode: SURFACE / AIR. */
    record RateOption(String name, ServiceMode mode, RateResponse rate) { }

    /**
     * Every option the partner offers for this request (called after SERVICEABLE). Default: the single getRate() answer.
     * Clients whose API returns several options (XpressBees B2C) override this so all of them are shown.
     */
    default List<RateOption> getRates(RequestParamRecord request) {
        return List.of(new RateOption(null, ServiceMode.SURFACE, getRate(request)));
    }
}
