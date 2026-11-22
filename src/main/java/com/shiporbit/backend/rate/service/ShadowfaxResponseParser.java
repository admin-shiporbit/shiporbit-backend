package com.shiporbit.backend.rate.service;

import com.shiporbit.backend.error.ErrorCode;
import com.shiporbit.backend.exception.PartnerApiException;
import com.shiporbit.backend.rate.dto.request.RequestParamRecord;
import com.shiporbit.backend.rate.dto.response.RateResponse;
import com.shiporbit.backend.rate.serviceability.Serviceability;
import com.shiporbit.backend.rate.serviceability.ServiceabilityJson;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Request body and response mapping for the Shadowfax rate calculator.
 * Answer (sample from the business, 2026-11-16): {"message": "Success", "zone": "CD", "shipping_rate": "79.00", "gst": "14.22"}.
 * shipping_rate is pre-tax (14.22 = 18% of 79.00), so finalFreight = shipping_rate + gst.
 */
final class ShadowfaxResponseParser {

    private static final String SUCCESS = "success";
    private static final BigDecimal GRAMS_PER_KG = BigDecimal.valueOf(1000);

    private ShadowfaxResponseParser() {
    }

    /** Body: integer pincodes, weight in kg (3 dp) = max(dead, volumetric), service. */
    static Map<String, Object> requestBody(RequestParamRecord r, String service, BigDecimal volumetricDivisor) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("origin_pincode", Integer.parseInt(r.sourcePinCode()));
        body.put("destination_pincode", Integer.parseInt(r.destinationPinCode()));
        body.put("weight", weightKg(r, volumetricDivisor));
        body.put("service", service);
        return body;
    }

    /** max(dead weight, L x W x H x boxes / divisor), kg, 3 dp, never below 0.001. */
    static BigDecimal weightKg(RequestParamRecord r, BigDecimal volumetricDivisor) {
        BigDecimal dead = BigDecimal.valueOf(r.weight() == null ? 0 : r.weight())
                .divide(GRAMS_PER_KG, 3, RoundingMode.HALF_UP);
        BigDecimal volumetric = BigDecimal.ZERO;
        if (r.dimension() != null && r.dimension().getLength() != null && r.dimension().getWidth() != null
                && r.dimension().getHeight() != null && volumetricDivisor.signum() > 0) {
            int boxes = Math.max(1, r.dimension().getBoxCount());
            volumetric = BigDecimal.valueOf(r.dimension().getLength())
                    .multiply(BigDecimal.valueOf(r.dimension().getWidth()))
                    .multiply(BigDecimal.valueOf(r.dimension().getHeight()))
                    .multiply(BigDecimal.valueOf(boxes))
                    .divide(volumetricDivisor, 3, RoundingMode.HALF_UP);
        }
        return dead.max(volumetric).max(new BigDecimal("0.001"));
    }

    /** Success with a positive shipping_rate -> SERVICEABLE (zone in the reason), anything else -> UNKNOWN. */
    static Serviceability serviceability(Object response) {
        Map<String, Object> m = ServiceabilityJson.asMap(response);
        if (isSuccess(m) && EkartResponseParser.number(m.get("shipping_rate")).signum() > 0) {
            return Serviceability.yes("Shadowfax zone " + m.get("zone"));
        }
        return Serviceability.unknown(ErrorCode.PARTNER_BAD_RESPONSE, "Shadowfax: unexpected answer: " + m.get("message"));
    }

    /**
     * HTTP error body -> NOT_SERVICEABLE when the message says the lane / pincode is not serviceable, else null
     * (caller treats it as UNKNOWN). Error wording is not documented; adjust when a real one is seen.
     */
    static Serviceability fromHttpError(String body) {
        String text = body == null ? "" : body.toLowerCase(Locale.ROOT);
        if (text.contains("not serviceable") || text.contains("unserviceable") || text.contains("non serviceable")
                || text.contains("not service")) {
            return Serviceability.no(ErrorCode.NOT_SERVICEABLE, "Shadowfax: " + body);
        }
        return null;
    }

    /** Answer -> RateResponse: base = shipping_rate, gst = gst, final = shipping_rate + gst. */
    static RateResponse rate(Object response, String code, String name) {
        Map<String, Object> m = ServiceabilityJson.asMap(response);
        BigDecimal shipping = EkartResponseParser.number(m.get("shipping_rate"));
        if (!isSuccess(m) || shipping.signum() <= 0) {
            throw new PartnerApiException(ErrorCode.PARTNER_BAD_RESPONSE,
                    "Shadowfax: no shipping_rate in response (" + m.get("message") + ")", null, HttpStatus.BAD_GATEWAY.value());
        }
        BigDecimal gst = EkartResponseParser.number(m.get("gst"));
        return new RateResponse(code, name, shipping, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                BigDecimal.ZERO, gst, shipping.add(gst).setScale(2, RoundingMode.HALF_UP));
    }

    private static boolean isSuccess(Map<String, Object> m) {
        Object message = m.get("message");
        return message != null && SUCCESS.equalsIgnoreCase(message.toString().trim());
    }
}
