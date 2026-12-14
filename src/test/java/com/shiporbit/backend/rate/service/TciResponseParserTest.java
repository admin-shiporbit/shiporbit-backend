package com.shiporbit.backend.rate.service;

import com.shiporbit.backend.dto.Dimension;
import com.shiporbit.backend.exception.PartnerApiException;
import com.shiporbit.backend.rate.dto.request.RequestParamRecord;
import com.shiporbit.backend.rate.dto.response.RateResponse;
import com.shiporbit.backend.rate.serviceability.Serviceability;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * TCI documents requests only. Response samples here are ASSUMED shapes - replace them with real responses
 * after the first live call.
 */
class TciResponseParserTest {

    private static RequestParamRecord request(boolean cod) {
        // 2.5 kg, 30 x 20 x 10 cm, 1 box, invoice 5000.
        return new RequestParamRecord(2500.0, "401402", "389151", new Dimension(10.0, 20.0, 30.0, 1), false, null,
                5000.0, null, false, Map.of("cod", cod, "deliveryMode", "SURFACE", "codAmount", cod ? 6000.0 : 0.0));
    }

    @Test
    void bodyMatchesDocumentFieldsInKg() {
        Map<String, Object> body = TciResponseParser.shippingCostBody(request(true), false, 5000, "T");
        assertEquals("401402", body.get("fromPinCode"));
        assertEquals("389151", body.get("toPinCode"));
        assertEquals("SURFACE", body.get("serviceMode"));
        assertEquals(2.5, body.get("productWeight"));
        assertEquals(1.2, body.get("volumetricWeight"));   // 6000 / 5000
        assertEquals(5000.0, body.get("productInvoiceAmount"));
        assertEquals("Y", body.get("codFlag"));
        assertEquals(6000.0, body.get("codAmt"));
        assertEquals("T", body.get("fodFlag"));
    }

    @Test
    void prepaidSendsNoCodAndGramsWhenConfigured() {
        Map<String, Object> body = TciResponseParser.shippingCostBody(request(false), true, 5000, "T");
        assertEquals("N", body.get("codFlag"));
        assertEquals(0.0, body.get("codAmt"));
        assertEquals(2500.0, body.get("productWeight"));
        assertEquals(1200.0, body.get("volumetricWeight"));
    }

    @Test
    void serviceabilityFlagAndMessage() {
        assertEquals(Serviceability.Status.SERVICEABLE, TciResponseParser.pin(Map.of("isServiceable", "Y"), "122001").status());
        assertEquals(Serviceability.Status.NOT_SERVICEABLE,
                TciResponseParser.pin(Map.of("data", Map.of("serviceable", false)), "122001").status());
        assertEquals(Serviceability.Status.NOT_SERVICEABLE,
                TciResponseParser.pin(Map.of("message", "Pincode not serviceable"), "999999").status());
        assertEquals(Serviceability.Status.UNKNOWN, TciResponseParser.pin(Map.of("pincode", "122001"), "122001").status());
    }

    @Test
    void shippingCostTotalGstAndFreight() {
        RateResponse r = TciResponseParser.shippingCost(
                List.of(Map.of("basicFreight", "200.00", "gstAmount", 45, "totalAmount", "295.00")), "tci", "TCI Express");
        assertEquals(new BigDecimal("295.00"), r.finalFreight());
        assertEquals(0, new BigDecimal("45").compareTo(r.gst()));
        assertEquals(0, new BigDecimal("200.00").compareTo(r.baseFreight()));
        assertEquals(0, new BigDecimal("50.00").compareTo(r.handlingCharges()));
    }

    @Test
    void noTotalOrFailureStatusIsError() {
        assertThrows(PartnerApiException.class, () -> TciResponseParser.shippingCost(Map.of("message", "x"), "tci", "TCI"));
        assertThrows(PartnerApiException.class,
                () -> TciResponseParser.shippingCost(Map.of("success", false, "totalAmount", 10, "message", "Invalid pincode"), "tci", "TCI"));
    }
}
