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
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * TCI Express request/response mapping. Pure (no Spring, no network) so it is unit-tested.
 * Requests follow TCI's "API V1.1" document. RESPONSES ARE NOT DOCUMENTED: the parsing below searches for
 * common field names and is unverified. After the first real call, check the DEBUG lines
 * "TCI serviceability response" / "TCI shipping cost response" and tighten this class to the real fields.
 */
final class TciResponseParser {

    /** Candidate keys (lower case) for the final amount, most specific first. */
    static final List<String> TOTAL_KEYS = List.of("grandtotal", "totalamount", "totalfreight", "totalcharges",
            "totalcharge", "totalcost", "totalshippingcost", "netamount", "netpayable", "total", "shippingcost", "amount");
    /** Candidate keys (lower case) for GST. */
    static final List<String> GST_KEYS = List.of("gst", "gstamount", "totalgst", "taxamount", "totaltax", "tax", "igst");
    /** Candidate keys (lower case) for the base freight. */
    static final List<String> FREIGHT_KEYS = List.of("basicfreight", "basefreight", "freightcharge", "freightcharges", "freight");

    private TciResponseParser() {
    }

    // ---------------------------------------------------------------- serviceability

    /** GET PincodeServiceable?Pincode= -> SERVICEABLE / NOT_SERVICEABLE from a serviceable flag; else UNKNOWN. */
    static Serviceability pin(Object response, String pin) {
        Object root = unwrapList(response);
        Optional<Boolean> flag = ServiceabilityJson.findFlag(root);
        if (flag.isPresent()) {
            return flag.get() ? Serviceability.yes("TCI serves pincode " + pin)
                    : Serviceability.no(ErrorCode.NOT_SERVICEABLE, "TCI does not serve pincode " + pin + message(root));
        }
        String text = String.valueOf(firstValue(root, List.of("message", "msg", "remark", "remarks", "status"))).toLowerCase(Locale.ROOT);
        if (text.contains("not serviceable") || text.contains("non serviceable") || text.contains("non-serviceable")) {
            return Serviceability.no(ErrorCode.NOT_SERVICEABLE, "TCI does not serve pincode " + pin + message(root));
        }
        return Serviceability.unknown(ErrorCode.SERVICEABILITY_UNCONFIRMED,
                "TCI serviceability: no serviceable flag in response for " + pin);
    }

    // ---------------------------------------------------------------- shipping cost request

    /**
     * POST ShippingCostProcessOnMode body, as in TCI's sample:
     * {fromPinCode, toPinCode, serviceMode, productWeight, volumetricWeight, productInvoiceAmount, codFlag, codAmt, fodFlag}.
     * request.weight() is total grams; volumetric = L x W x H (cm) x boxes / divisor. Both sent in kg (or grams when weight-unit = G).
     */
    static Map<String, Object> shippingCostBody(RequestParamRecord r, boolean grams, int volumetricDivisor, String fodFlag) {
        Map<String, Object> o = r.partnerOptions();
        boolean cod = Boolean.TRUE.equals(o.get("cod"));
        double codAmount = o.get("codAmount") instanceof Number n ? n.doubleValue() : 0.0;
        String mode = String.valueOf(o.getOrDefault("deliveryMode", "SURFACE")).toUpperCase(Locale.ROOT);

        BigDecimal deadKg = BigDecimal.valueOf(r.weight() == null ? 0.0 : r.weight()).divide(BigDecimal.valueOf(1000), 3, RoundingMode.HALF_UP);
        BigDecimal volKg = BigDecimal.ZERO;
        if (r.dimension() != null && r.dimension().getLength() != null && r.dimension().getWidth() != null && r.dimension().getHeight() != null) {
            int boxes = Math.max(1, r.dimension().getBoxCount());
            volKg = BigDecimal.valueOf(r.dimension().getLength() * r.dimension().getWidth() * r.dimension().getHeight() * boxes)
                    .divide(BigDecimal.valueOf(volumetricDivisor), 3, RoundingMode.HALF_UP);
        }

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("fromPinCode", r.sourcePinCode());
        body.put("toPinCode", r.destinationPinCode());
        body.put("serviceMode", "AIR".equals(mode) || "EXPRESS".equals(mode) ? "AIR" : "SURFACE");
        body.put("productWeight", weight(deadKg, grams));
        body.put("volumetricWeight", weight(volKg, grams));
        body.put("productInvoiceAmount", r.inventoryAmout());
        body.put("codFlag", cod ? "Y" : "N");
        body.put("codAmt", cod ? codAmount : 0.0);
        body.put("fodFlag", fodFlag);
        return body;
    }

    /** Sent as a plain JSON number: kg with 3 decimals, or whole grams rounded up. */
    private static double weight(BigDecimal kg, boolean grams) {
        return grams ? kg.multiply(BigDecimal.valueOf(1000)).setScale(0, RoundingMode.CEILING).doubleValue()
                : kg.setScale(3, RoundingMode.HALF_UP).doubleValue();
    }

    // ---------------------------------------------------------------- shipping cost response

    /**
     * Shipping cost answer -> RateResponse. Takes the first total-like field as finalFreight (assumed to include GST),
     * a GST-like field as gst and a freight-like field as base freight. No total, or success/status = false -> error.
     */
    static RateResponse shippingCost(Object response, String code, String name) {
        Object root = unwrapList(response);
        Map<String, Object> m = ServiceabilityJson.asMap(root);
        for (String k : List.of("success", "status", "isSuccess")) {
            Object v = valueIgnoreCase(m, k);
            if (v instanceof Boolean b && !b) {
                throw new PartnerApiException(ErrorCode.PARTNER_BAD_RESPONSE, "TCI shipping cost failed" + message(root), null,
                        HttpStatus.BAD_GATEWAY.value());
            }
        }
        BigDecimal total = number(firstValue(root, TOTAL_KEYS));
        if (total.signum() <= 0) {
            throw new PartnerApiException(ErrorCode.PARTNER_BAD_RESPONSE,
                    "TCI shipping cost: no total amount in response" + message(root), null, HttpStatus.BAD_GATEWAY.value());
        }
        BigDecimal gst = number(firstValue(root, GST_KEYS));
        BigDecimal freight = number(firstValue(root, FREIGHT_KEYS));
        if (freight.signum() <= 0) {
            freight = total.subtract(gst).max(BigDecimal.ZERO);
        }
        BigDecimal other = total.subtract(gst).subtract(freight).max(BigDecimal.ZERO);
        return new RateResponse(code, name, freight, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                other, gst, total.setScale(2, RoundingMode.HALF_UP));
    }

    // ---------------------------------------------------------------- helpers

    /** [ {...} ] -> {...}; {data: {...}} stays as is (search is depth-first anyway). */
    static Object unwrapList(Object response) {
        if (response instanceof List<?> l && !l.isEmpty()) {
            return l.get(0);
        }
        return response;
    }

    /** Depth-first: first value whose key (case-insensitive) matches the earliest candidate that exists anywhere. */
    static Object firstValue(Object node, List<String> keys) {
        for (String key : keys) {
            Object v = find(node, key);
            if (v != null) {
                return v;
            }
        }
        return null;
    }

    private static Object find(Object node, String keyLower) {
        if (node instanceof Map<?, ?> map) {
            for (Map.Entry<?, ?> e : map.entrySet()) {
                if (String.valueOf(e.getKey()).toLowerCase(Locale.ROOT).equals(keyLower) && !(e.getValue() instanceof Map) && !(e.getValue() instanceof List)) {
                    return e.getValue();
                }
            }
            for (Object v : map.values()) {
                Object found = find(v, keyLower);
                if (found != null) return found;
            }
        } else if (node instanceof List<?> list) {
            for (Object v : list) {
                Object found = find(v, keyLower);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static Object valueIgnoreCase(Map<String, Object> m, String key) {
        for (Map.Entry<String, Object> e : m.entrySet()) {
            if (e.getKey() != null && e.getKey().equalsIgnoreCase(key)) return e.getValue();
        }
        return null;
    }

    private static String message(Object root) {
        Object msg = firstValue(root, List.of("message", "msg", "error", "errormessage", "remark", "remarks"));
        return msg == null || msg.toString().isBlank() ? "" : " (" + msg + ")";
    }

    static BigDecimal number(Object v) {
        if (v instanceof Number n) {
            return new BigDecimal(n.toString());
        }
        if (v != null) {
            String s = v.toString().replace(",", "").replace("₹", "").trim();
            if (!s.isEmpty()) {
                try {
                    return new BigDecimal(s);
                } catch (NumberFormatException ignored) {
                    // not a number -> 0
                }
            }
        }
        return BigDecimal.ZERO;
    }
}
