package com.shiporbit.backend.rate.service;

import com.shiporbit.backend.dto.Dimension;
import com.shiporbit.backend.exception.PartnerApiException;
import com.shiporbit.backend.rate.dto.request.RequestParamRecord;
import com.shiporbit.backend.rate.dto.response.RateResponse;
import com.shiporbit.backend.rate.entity.ServiceMode;
import com.shiporbit.backend.rate.serviceability.Serviceability;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Response shape as received from XpressBees (sample shared 2026-11-17, trimmed). */
class XpressBeesB2cResponseParserTest {

    private static final BigDecimal GST = new BigDecimal("18");

    private static final Map<String, Object> ANSWER = Map.of("status", true, "data", List.of(
            Map.of("id", "1", "name", "Surface Xpressbees 0.5 K.G", "freight_charges", 62, "cod_charges", 30, "total_charges", 92),
            Map.of("id", "2", "name", "Air Xpressbees 0.5 K.G", "freight_charges", 40, "cod_charges", 30, "total_charges", 70),
            Map.of("id", "3", "name", "Xpressbees 1 K.G", "freight_charges", "80.50", "cod_charges", "30", "total_charges", "110.50")));

    @Test
    void requestBodyCodUsesCodAmountAndGrams() {
        RequestParamRecord r = new RequestParamRecord(2500.4, "110001", "400001", new Dimension(10.2, 20.0, 30.0, 1),
                false, null, 999.0, null, false, Map.of("cod", true, "codAmount", 1200.0));
        Map<String, Object> body = XpressBeesB2cResponseParser.requestBody(r);
        assertEquals("110001", body.get("origin"));
        assertEquals("400001", body.get("destination"));
        assertEquals("cod", body.get("payment_type"));
        assertEquals("1200.00", body.get("order_amount"));
        assertEquals("2501", body.get("weight"));
        assertEquals("30", body.get("length"));
        assertEquals("20", body.get("breadth"));
        assertEquals("11", body.get("height"));
    }

    @Test
    void cheapestNonAirOptionIsQuoted() {
        // 92 incl. 18% GST -> pre-tax 77.97, GST 14.03; COD 30 -> 25.42 pre-tax; base = 77.97 - 25.42.
        RateResponse rate = XpressBeesB2cResponseParser.rate(ANSWER, "xpressbees", "XpressBees", GST);
        assertEquals(new BigDecimal("52.55"), rate.baseFreight());
        assertEquals(new BigDecimal("25.42"), rate.handlingCharges());
        assertEquals(new BigDecimal("14.03"), rate.gst());
        assertEquals(new BigDecimal("92.00"), rate.finalFreight());
        assertEquals(rate.finalFreight().subtract(rate.gst()), rate.baseFreight().add(rate.handlingCharges()));
    }

    @Test
    void zeroIncludedGstKeepsChargesAsIs() {
        RateResponse rate = XpressBeesB2cResponseParser.rate(ANSWER, "xpressbees", "XpressBees", BigDecimal.ZERO);
        assertEquals(new BigDecimal("62"), rate.baseFreight());
        assertEquals(new BigDecimal("30"), rate.handlingCharges());
        assertEquals(new BigDecimal("92.00"), rate.finalFreight());
        assertEquals(BigDecimal.ZERO, rate.gst());
    }

    @Test
    void serviceability() {
        assertEquals(Serviceability.Status.SERVICEABLE,
                XpressBeesB2cResponseParser.serviceability(ANSWER, "110001", "400001").status());
        assertEquals(Serviceability.Status.NOT_SERVICEABLE,
                XpressBeesB2cResponseParser.serviceability(Map.of("status", true, "data", List.of()), "110001", "400001").status());
        assertEquals(Serviceability.Status.NOT_SERVICEABLE,
                XpressBeesB2cResponseParser.serviceability(Map.of("status", false, "message", "Pincode not serviceable"), "110001", "999999").status());
        assertEquals(Serviceability.Status.UNKNOWN,
                XpressBeesB2cResponseParser.serviceability(Map.of("foo", 1), "110001", "400001").status());
    }

    @Test
    void allOptionsCheapestFirstWithAirMarked() {
        List<DeliveryPartnerClient.RateOption> options = XpressBeesB2cResponseParser.options(ANSWER, "xpressbees", "XpressBees", GST);
        assertEquals(List.of("Air Xpressbees 0.5 K.G", "Surface Xpressbees 0.5 K.G", "Xpressbees 1 K.G"),
                options.stream().map(DeliveryPartnerClient.RateOption::name).toList());
        assertEquals(ServiceMode.AIR, options.get(0).mode());
        assertEquals(ServiceMode.SURFACE, options.get(1).mode());
        assertEquals(new BigDecimal("110.50"), options.get(2).rate().finalFreight());
    }

    @Test
    void airOnlyIsNotQuoted() {
        Map<String, Object> airOnly = Map.of("status", true, "data", List.of(
                Map.of("name", "Air Xpressbees", "freight_charges", 40, "cod_charges", 0, "total_charges", 40)));
        assertEquals(Serviceability.Status.NOT_SERVICEABLE,
                XpressBeesB2cResponseParser.serviceability(airOnly, "110001", "400001").status());
        assertThrows(PartnerApiException.class, () -> XpressBeesB2cResponseParser.rate(airOnly, "xpressbees", "XpressBees", GST));
    }
}
