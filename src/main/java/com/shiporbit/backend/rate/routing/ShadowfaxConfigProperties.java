package com.shiporbit.backend.rate.routing;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.math.BigDecimal;

import static com.shiporbit.backend.rate.util.CommonUtil.notBlank;

/**
 * Shadowfax B2C live rate API (rate-aggregator.shadowfax in application.yaml). Token comes from env vars only.
 * Used up to maxWeightKg chargeable weight (max of dead and volumetric); heavier shipments are Shadowfax B2B (not built yet -> not quoted).
 *
 * @param apiToken          static API token, sent as "Authorization: Token {apiToken}" (no login call)
 * @param rateEndpoint      POST {origin_pincode, destination_pincode, weight (kg), service}
 *                          -> {message: "Success", zone, shipping_rate, gst} (amounts as strings)
 * @param forwardService    "service" value for forward shipments; the sample request used "reverse" - confirm with Shadowfax
 * @param maxWeightKg       B2C limit on chargeable weight, inclusive (default 5 kg)
 * @param volumetricDivisor weight sent = max(dead, L x W x H x boxes / divisor) kg, since the API takes no dimensions
 */
@ConfigurationProperties(prefix = "rate-aggregator.shadowfax")
public record ShadowfaxConfigProperties(
        String apiToken,
        String routerUrl,
        String rateEndpoint,
        String forwardService,
        BigDecimal maxWeightKg,
        BigDecimal volumetricDivisor,
        Integer connectTimeoutSeconds,
        Integer readTimeoutSeconds) {

    public ShadowfaxConfigProperties {
        forwardService = notBlank(forwardService) ? forwardService.trim() : "regular";
        maxWeightKg = maxWeightKg == null ? BigDecimal.valueOf(5) : maxWeightKg;
        volumetricDivisor = volumetricDivisor == null ? BigDecimal.valueOf(5000) : volumetricDivisor;
        connectTimeoutSeconds = connectTimeoutSeconds == null ? 2 : connectTimeoutSeconds;
        readTimeoutSeconds = readTimeoutSeconds == null ? 6 : readTimeoutSeconds;
    }

    /** Token present? Without it the client answers UNKNOWN / PARTNER_NOT_CONFIGURED instead of calling Shadowfax. */
    public boolean configured() {
        return notBlank(apiToken) && notBlank(routerUrl);
    }
}
