package com.shiporbit.backend.rate.routing;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.math.BigDecimal;


import static com.shiporbit.backend.rate.util.CommonUtil.notBlank;

/**
 * XpressBees B2C shipment API (rate-aggregator.xpressbees-b2c in application.yaml). Secrets come from env vars only.
 * Partner 14 (XPRESSBEES) B2C, every weight; quoted next to the XB-B2B rate card (V16).
 *
 * @param loginEndpoint   POST {email, password} -> {status, data: token}
 * @param rateEndpoint    POST courier serviceability -> {status, data: [{name, freight_charges, cod_charges, total_charges, ...}]}
 * @param tokenTtlMinutes token lifetime used when the login answer carries no expiry (neither expires_in nor a JWT exp)
 * @param includedGstPercent GST % already inside XpressBees' charges (default 18). The parser takes it out so ShipOrbit's
 *                        margin + GST (MarginTaxPolicy) apply to the pre-tax amount. 0 = charges have no GST.
 */
@ConfigurationProperties(prefix = "rate-aggregator.xpressbees-b2c")
public record XpressBeesB2cConfigProperties(
        String username,
        String password,
        String routerUrl,
        String loginEndpoint,
        String rateEndpoint,
        Integer tokenTtlMinutes,
        BigDecimal includedGstPercent,
        Integer connectTimeoutSeconds,
        Integer readTimeoutSeconds) {

    public XpressBeesB2cConfigProperties {
        tokenTtlMinutes = tokenTtlMinutes == null ? 60 : tokenTtlMinutes;
        includedGstPercent = includedGstPercent == null || includedGstPercent.signum() < 0 ? new BigDecimal("18") : includedGstPercent;
        connectTimeoutSeconds = connectTimeoutSeconds == null ? 2 : connectTimeoutSeconds;
        readTimeoutSeconds = readTimeoutSeconds == null ? 6 : readTimeoutSeconds;
    }

    /** Credentials present? Without them the client answers UNKNOWN / PARTNER_NOT_CONFIGURED instead of calling XpressBees. */
    public boolean configured() {
        return notBlank(username) && notBlank(password) && notBlank(routerUrl);
    }
}
