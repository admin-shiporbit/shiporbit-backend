package com.shiporbit.backend.rate.api;

import com.shiporbit.backend.dto.Dimension;
import com.shiporbit.backend.rate.dto.request.RequestParamRecord;
import com.shiporbit.backend.rate.entity.PaymentMode;
import com.shiporbit.backend.rate.service.DelhiveryB2cRateClient;
import com.shiporbit.backend.rate.service.DelhiveryPartnerClient;
import com.shiporbit.backend.rate.service.EkartPartnerClient;
import com.shiporbit.backend.rate.service.ShreeMarutiPartnerClient;
import com.shiporbit.backend.rate.serviceability.Serviceability;
import com.shiporbit.backend.rate.serviceability.ServiceabilityCheckRequest;
import com.shiporbit.backend.rate.serviceability.ServiceabilityCheckResponse;
import com.shiporbit.backend.rate.serviceability.ServiceabilityCheckResponse.Result;
import com.shiporbit.backend.logging.Flow;
import jakarta.validation.Valid;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Partner serviceability check, same calls the quote flow makes (and the same cache).
 * POST /api/v1/rates/serviceability - for testing partner APIs and for the frontend's pincode check.
 * To bypass cached answers: POST /api/v1/rate-cards/cache/evict (ADMIN) first.
 */
@RestController
@RequestMapping("/api/v1/rates/serviceability")
public class ServiceabilityController {

    private static final Logger LOGGER = LoggerFactory.getLogger(ServiceabilityController.class);

    private final DelhiveryPartnerClient delhivery;
    private final DelhiveryB2cRateClient delhiveryB2c;
    private final ShreeMarutiPartnerClient shreeMaruti;
    private final EkartPartnerClient ekart;

    public ServiceabilityController(DelhiveryPartnerClient delhivery, DelhiveryB2cRateClient delhiveryB2c,
                                    ShreeMarutiPartnerClient shreeMaruti, EkartPartnerClient ekart) {
        this.delhivery = delhivery;
        this.delhiveryB2c = delhiveryB2c;
        this.shreeMaruti = shreeMaruti;
        this.ekart = ekart;
    }

    @PostMapping
    public ServiceabilityCheckResponse check(@Valid @RequestBody ServiceabilityCheckRequest request) {
        RequestParamRecord params = toParams(request);
        List<Result> results = new ArrayList<>();
        Flow.step(LOGGER, "Serviceability check: {} -> {}, {} kg, {}, partners {}", request.originPincode(),
                request.destinationPincode(), request.weightKg(), request.paymentMode(),
                request.partners() == null || request.partners().isEmpty() ? "ALL" : request.partners());
        if (request.wants("DELHIVERY")) {
            // B2C and B2B (LTL) are both quoted since 2026-11-17, so both are checked.
            try (Flow.Scope s = Flow.begin(LOGGER, "DELHIVERY (B2C)")) {
                results.add(result("DELHIVERY", "B2C", delhiveryB2c.checkLane(params)));
            }
            try (Flow.Scope s = Flow.begin(LOGGER, "DELHIVERY (LTL)")) {
                results.add(result("DELHIVERY", "LTL", delhivery.checkServiceability(params)));
            }
        }
        if (request.wants("SHREE_MARUTI")) {
            try (Flow.Scope s = Flow.begin(LOGGER, "SHREE_MARUTI (ECOMM)")) {
                results.add(result("SHREE_MARUTI", "ECOMM", shreeMaruti.checkServiceability(params)));
            }
            if (request.hyperlocalPickup() != null || request.hyperlocalDrop() != null) {
                try (Flow.Scope s = Flow.begin(LOGGER, "SHREE_MARUTI (HYPERLOCAL)")) {
                    results.add(result("SHREE_MARUTI", "HYPERLOCAL", shreeMaruti.checkHyperlocal(
                            request.hyperlocalPickup(), request.hyperlocalDrop(), request.paymentMode() == PaymentMode.COD)));
                }
            }
        }
        if (request.wants("EKART")) {
            try (Flow.Scope s = Flow.begin(LOGGER, "EKART (ELITE)")) {
                results.add(result("EKART", "ELITE", ekart.checkServiceability(params)));
            }
        }
        Flow.step(LOGGER, "Serviceability results: {}", results.stream()
                .map(r -> r.partner() + "/" + r.api() + "=" + r.status() + (r.errorCode() == null ? "" : "[" + r.errorCode() + "]"))
                .toList());
        return new ServiceabilityCheckResponse(request.originPincode(), request.destinationPincode(), results);
    }

    private static Result result(String partner, String api, Serviceability s) {
        return new Result(partner, api, s.status(), s.errorCode() == null ? null : s.errorCode().code(), s.reason());
    }

    /** Same shape LivePartnerQuoteProvider builds: weight in grams, Delhivery payment_mode cod/prepaid, ShreeMurti cod flag. */
    private static RequestParamRecord toParams(ServiceabilityCheckRequest r) {
        boolean cod = r.paymentMode() == PaymentMode.COD;
        Dimension d = new Dimension();
        d.setLength(dbl(r.lengthCm()));
        d.setWidth(dbl(r.widthCm()));
        d.setHeight(dbl(r.heightCm()));
        d.setBoxCount(1);
        return new RequestParamRecord(
                r.weightKg().multiply(BigDecimal.valueOf(1000)).doubleValue(),
                r.originPincode(), r.destinationPincode(), d, false,
                cod ? "cod" : "prepaid", 0.0, null, false,
                Map.of("cod", cod));
    }

    private static Double dbl(BigDecimal v) {
        return v == null ? null : v.doubleValue();
    }
}
