package com.shiporbit.backend.rate.service;

import com.shiporbit.backend.dto.Dimension;
import com.shiporbit.backend.exception.PartnerApiException;
import com.shiporbit.backend.rate.dto.request.RequestParamRecord;
import com.shiporbit.backend.rate.dto.response.RateResponse;
import com.shiporbit.backend.rate.serviceability.Serviceability;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Answer shape from the business's sample (2026-11-16). */
class ShadowfaxResponseParserTest {

    private static final Map<String, Object> ANSWER =
            Map.of("message", "Success", "zone", "CD", "shipping_rate", "79.00", "gst", "14.22");
    private static final BigDecimal DIVISOR = BigDecimal.valueOf(5000);

    @Test
    void requestBodyUsesKgAndIntegerPincodes() {
        Map<String, Object> body = ShadowfaxResponseParser.requestBody(request(1500.0, new Dimension(10.0, 10.0, 10.0, 1)),
                "regular", DIVISOR);
        assertEquals(400001, body.get("origin_pincode"));
        assertEquals(110084, body.get("destination_pincode"));
        assertEquals(new BigDecimal("1.500"), body.get("weight"));
        assertEquals("regular", body.get("service"));
    }

    @Test
    void volumetricWinsWhenHeavier() {
        // 40 x 30 x 20 x 2 boxes / 5000 = 9.6 kg > 2 kg dead
        assertEquals(new BigDecimal("9.600"),
                ShadowfaxResponseParser.weightKg(request(2000.0, new Dimension(20.0, 30.0, 40.0, 2)), DIVISOR));
    }

    @Test
    void rateIsShippingPlusGst() {
        RateResponse rate = ShadowfaxResponseParser.rate(ANSWER, "shadowfax", "Shadowfax");
        assertEquals(new BigDecimal("79.00"), rate.baseFreight());
        assertEquals(new BigDecimal("14.22"), rate.gst());
        assertEquals(new BigDecimal("93.22"), rate.finalFreight());
    }

    @Test
    void serviceability() {
        assertEquals(Serviceability.Status.SERVICEABLE, ShadowfaxResponseParser.serviceability(ANSWER).status());
        assertEquals(Serviceability.Status.UNKNOWN,
                ShadowfaxResponseParser.serviceability(Map.of("message", "Something went wrong")).status());
        assertEquals(Serviceability.Status.NOT_SERVICEABLE,
                ShadowfaxResponseParser.fromHttpError("{\"message\": \"Pincode not serviceable\"}").status());
        assertNull(ShadowfaxResponseParser.fromHttpError("{\"detail\": \"Invalid token.\"}"));
    }

    @Test
    void failedAnswerThrows() {
        assertThrows(PartnerApiException.class,
                () -> ShadowfaxResponseParser.rate(Map.of("message", "Failure"), "shadowfax", "Shadowfax"));
    }

    private static RequestParamRecord request(double grams, Dimension d) {
        return new RequestParamRecord(grams, "400001", "110084", d, false, null, 500.0, null, false, Map.of());
    }
}
