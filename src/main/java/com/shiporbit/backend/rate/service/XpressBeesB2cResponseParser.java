package com.shiporbit.backend.rate.service;

import com.shiporbit.backend.error.ErrorCode;
import com.shiporbit.backend.exception.PartnerApiException;
import com.shiporbit.backend.rate.dto.request.RequestParamRecord;
import com.shiporbit.backend.rate.dto.response.RateResponse;
import com.shiporbit.backend.rate.entity.ServiceMode;
import com.shiporbit.backend.rate.serviceability.Serviceability;
import com.shiporbit.backend.rate.serviceability.ServiceabilityJson;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Request body and response mapping for the XpressBees B2C courier serviceability API.
 * <p>
 * The answer lists every XpressBees service (e.g. surface / air, weight variants) that serves the lane, each with
 * freight_charges, cod_charges and total_charges. An empty list means the lane is not serviceable.
 * options(): every priced service, cheapest first (air services marked AIR); rate(): the cheapest non-air one.
 * Shape confirmed with a real answer on 2026-11-17 (numbers, total_charges = freight_charges + cod_charges).
 * The charges INCLUDE GST (confirmed by ShipOrbit 2026-12-10): toRate() takes it out (includedGstPercent) and reports it
 * as gst, so LivePartnerQuoteProvider adds margin + GST on the pre-tax amount instead of on a GST-inclusive one.
 */
final class XpressBeesB2cResponseParser {

    private static final String PAYMENT_COD = "cod";
    private static final String PAYMENT_PREPAID = "prepaid";

    private XpressBeesB2cResponseParser() {
    }

    /** Body: pincodes, payment type, order amount, weight in grams and dimensions in cm (whole numbers, min 1). */
    static Map<String, Object> requestBody(RequestParamRecord r) {
        Map<String, Object> o = r.partnerOptions();
        boolean cod = Boolean.TRUE.equals(o.get("cod"));
        double codAmount = o.get("codAmount") instanceof Number n ? n.doubleValue() : 0.0;
        double orderAmount = cod && codAmount > 0 ? codAmount : r.inventoryAmout();

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("origin", r.sourcePinCode());
        body.put("destination", r.destinationPinCode());
        body.put("payment_type", cod ? PAYMENT_COD : PAYMENT_PREPAID);
        body.put("order_amount", BigDecimal.valueOf(orderAmount).setScale(2, RoundingMode.HALF_UP).toPlainString());
        body.put("weight", String.valueOf(EkartResponseParser.wholeUp(r.weight())));
        body.put("length", String.valueOf(EkartResponseParser.wholeUp(r.dimension() == null ? null : r.dimension().getLength())));
        body.put("breadth", String.valueOf(EkartResponseParser.wholeUp(r.dimension() == null ? null : r.dimension().getWidth())));
        body.put("height", String.valueOf(EkartResponseParser.wholeUp(r.dimension() == null ? null : r.dimension().getHeight())));
        return body;
    }

    /** Lane serviceability from the answer: options -> SERVICEABLE, empty / status false -> NOT_SERVICEABLE, else UNKNOWN. */
    static Serviceability serviceability(Object response, String origin, String destination) {
        Map<String, Object> m = ServiceabilityJson.asMap(response);
        if (m.isEmpty() || !m.containsKey("status")) {
            return Serviceability.unknown(ErrorCode.PARTNER_BAD_RESPONSE, "XpressBees: unreadable serviceability answer");
        }
        if (!ServiceabilityJson.isYes(m.get("status"))) {
            // XpressBees puts the reason in "data" when status is false, e.g. "Origin Pincode Not Servicable."
            Object message = m.get("data") instanceof String s ? s : m.get("message");
            return Serviceability.no(ErrorCode.NOT_SERVICEABLE,
                    "XpressBees: lane " + origin + " -> " + destination + " not serviceable" + (message == null ? "" : " (" + message + ")"));
        }
        return cheapestSurface(m)
                .map(opt -> Serviceability.yes("XpressBees " + String.valueOf(opt.get("name")) + " serves " + origin + " -> " + destination))
                .orElseGet(() -> Serviceability.no(ErrorCode.NOT_SERVICEABLE,
                        "XpressBees: no surface service for " + origin + " -> " + destination));
    }

    /** Cheapest non-air option -> RateResponse (base = freight, handling = COD charge, both pre-tax; gst = GST inside total_charges). */
    static RateResponse rate(Object response, String code, String name, BigDecimal includedGstPercent) {
        Map<String, Object> m = ServiceabilityJson.asMap(response);
        Map<String, Object> opt = cheapestSurface(m).orElseThrow(() -> new PartnerApiException(ErrorCode.PARTNER_BAD_RESPONSE,
                "XpressBees: no priced surface option in response", null, HttpStatus.BAD_GATEWAY.value()));
        return toRate(opt, code, name, includedGstPercent);
    }

    /** Every priced option, cheapest first. Name = XpressBees service name, e.g. "Xpressbees 1 K.G"; "Air ..." -> AIR. */
    static List<DeliveryPartnerClient.RateOption> options(Object response, String code, String name, BigDecimal includedGstPercent) {
        return ServiceabilityJson.asList(ServiceabilityJson.asMap(response).get("data")).stream()
                .map(ServiceabilityJson::asMap)
                .filter(o -> price(o).signum() > 0)
                .sorted(Comparator.comparing(XpressBeesB2cResponseParser::price))
                .map(o -> new DeliveryPartnerClient.RateOption(String.valueOf(o.get("name")),
                        isAir(o.get("name")) ? ServiceMode.AIR : ServiceMode.SURFACE, toRate(o, code, name, includedGstPercent)))
                .toList();
    }

    /**
     * total_charges (incl. GST) -> pre-tax = total / (1 + gst%/100), gst = total - pre-tax.
     * COD charge is taken out the same way; base freight = pre-tax - pre-tax COD, so base + handling = pre-tax exactly.
     */
    static RateResponse toRate(Map<String, Object> opt, String code, String name, BigDecimal includedGstPercent) {
        BigDecimal total = price(opt).setScale(2, RoundingMode.HALF_UP);
        BigDecimal codCharge = EkartResponseParser.number(opt.get("cod_charges"));
        BigDecimal gstPercent = includedGstPercent == null ? BigDecimal.ZERO : includedGstPercent;
        if (gstPercent.signum() <= 0) {
            BigDecimal freight = EkartResponseParser.number(opt.get("freight_charges"));
            return new RateResponse(code, name, freight, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                    codCharge, BigDecimal.ZERO, total);
        }
        BigDecimal divisor = BigDecimal.ONE.add(gstPercent.movePointLeft(2));
        BigDecimal preTax = total.divide(divisor, 2, RoundingMode.HALF_UP);
        BigDecimal codPreTax = codCharge.divide(divisor, 2, RoundingMode.HALF_UP);
        BigDecimal basePreTax = preTax.subtract(codPreTax).max(BigDecimal.ZERO);
        return new RateResponse(code, name, basePreTax, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                codPreTax, total.subtract(preTax), total);
    }

    private static Optional<Map<String, Object>> cheapestSurface(Map<String, Object> response) {
        List<?> options = ServiceabilityJson.asList(response.get("data"));
        return options.stream()
                .map(ServiceabilityJson::asMap)
                .filter(o -> !isAir(o.get("name")))
                .filter(o -> price(o).signum() > 0)
                .min(Comparator.comparing(XpressBeesB2cResponseParser::price));
    }

    private static BigDecimal price(Map<String, Object> option) {
        BigDecimal total = EkartResponseParser.number(option.get("total_charges"));
        return total.signum() > 0 ? total
                : EkartResponseParser.number(option.get("freight_charges")).add(EkartResponseParser.number(option.get("cod_charges")));
    }

    private static boolean isAir(Object name) {
        return name != null && name.toString().toLowerCase(Locale.ROOT).contains("air");
    }
}
