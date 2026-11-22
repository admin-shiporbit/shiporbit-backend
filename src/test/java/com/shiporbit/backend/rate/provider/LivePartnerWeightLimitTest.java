package com.shiporbit.backend.rate.provider;

import com.shiporbit.backend.rate.core.QuoteRequest;
import com.shiporbit.backend.rate.core.ShipmentPackage;
import com.shiporbit.backend.rate.dto.request.RequestParamRecord;
import com.shiporbit.backend.rate.dto.response.RateResponse;
import com.shiporbit.backend.rate.entity.PaymentMode;
import com.shiporbit.backend.rate.entity.ShipmentDirection;
import com.shiporbit.backend.rate.service.DeliveryPartnerClient;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Live weight limit: dead weight by default (limit 10 kg here); chargeable weight when the client sets a volumetric
 * divisor (Shadowfax: 5 kg, divisor 5000).
 */
class LivePartnerWeightLimitTest {

    private static final DeliveryPartnerClient LIMITED = client(Optional.of(BigDecimal.TEN), Optional.empty());
    private static final DeliveryPartnerClient UNLIMITED = client(Optional.empty(), Optional.empty());
    private static final DeliveryPartnerClient CHARGEABLE_5KG =
            client(Optional.of(BigDecimal.valueOf(5)), Optional.of(BigDecimal.valueOf(5000)));

    @Test
    void upToAndIncludingLimitIsLive() {
        assertTrue(LivePartnerQuoteProvider.handlesWeight(LIMITED, request(1, "9.999")));
        assertTrue(LivePartnerQuoteProvider.handlesWeight(LIMITED, request(1, "10")));
        assertTrue(LivePartnerQuoteProvider.handlesWeight(LIMITED, request(2, "5")));
    }

    @Test
    void aboveLimitGoesToRateCard() {
        assertFalse(LivePartnerQuoteProvider.handlesWeight(LIMITED, request(1, "10.001")));
        assertFalse(LivePartnerQuoteProvider.handlesWeight(LIMITED, request(3, "4")));
    }

    @Test
    void noLimitAlwaysLive() {
        assertTrue(LivePartnerQuoteProvider.handlesWeight(UNLIMITED, request(10, "100")));
    }

    @Test
    void chargeableLimitUsesVolumetricWhenHeavier() {
        // 1 kg dead, 30x30x30 = 27000 cm3 / 5000 = 5.4 kg chargeable -> above 5 kg.
        assertFalse(LivePartnerQuoteProvider.handlesWeight(CHARGEABLE_5KG, request(1, "1", "30", "30", "30")));
        // 1 kg dead, 25x20x50 = 25000 cm3 / 5000 = 5.0 kg -> limit is inclusive.
        assertTrue(LivePartnerQuoteProvider.handlesWeight(CHARGEABLE_5KG, request(1, "1", "25", "20", "50")));
        // 2 boxes of 20x20x20 = 16000 cm3 / 5000 = 3.2 kg, dead 2 kg -> within.
        assertTrue(LivePartnerQuoteProvider.handlesWeight(CHARGEABLE_5KG, request(2, "1", "20", "20", "20")));
    }

    @Test
    void chargeableLimitUsesDeadWhenHeavier() {
        // 5.5 kg dead, tiny box -> above.
        assertFalse(LivePartnerQuoteProvider.handlesWeight(CHARGEABLE_5KG, request(1, "5.5", "10", "10", "10")));
        // 5 kg dead, tiny box -> within.
        assertTrue(LivePartnerQuoteProvider.handlesWeight(CHARGEABLE_5KG, request(1, "5", "10", "10", "10")));
    }

    @Test
    void deadWeightLimitIgnoresVolume() {
        // Same big box: dead-weight client still live at 1 kg.
        assertTrue(LivePartnerQuoteProvider.handlesWeight(LIMITED, request(1, "1", "60", "60", "60")));
    }

    private static QuoteRequest request(int count, String kgPerPiece) {
        return request(count, kgPerPiece, "10", "10", "10");
    }

    private static QuoteRequest request(int count, String kgPerPiece, String l, String w, String h) {
        ShipmentPackage p = new ShipmentPackage(count, new BigDecimal(kgPerPiece), new BigDecimal(l), new BigDecimal(w),
                new BigDecimal(h));
        return new QuoteRequest("110001", "400001", ShipmentDirection.FORWARD, PaymentMode.PREPAID, null, BigDecimal.valueOf(500),
                null, null, null, null, List.of(p), null, null, null, null);
    }

    private static DeliveryPartnerClient client(Optional<BigDecimal> max, Optional<BigDecimal> divisor) {
        return new DeliveryPartnerClient() {
            public String partnerCode() { return "x"; }
            public String partnerName() { return "X"; }
            public boolean isServiceable(RequestParamRecord r) { return true; }
            public RateResponse getRate(RequestParamRecord r) { return null; }
            @Override
            public Optional<BigDecimal> liveMaxWeightKg() { return max; }
            @Override
            public Optional<BigDecimal> liveLimitVolumetricDivisor() { return divisor; }
        };
    }
}
