package com.shiporbit.backend.rate.routing;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * TCI Express live API (rate-aggregator.tci in application.yaml). Secrets come from env vars only.
 * Source: TCI "API V1.1" document (API_B2C.docx). Request shapes are from that document; response shapes are
 * NOT documented - see TciResponseParser.
 *
 * @param username               login user (TCI_USERNAME)
 * @param password               login password (TCI_PASSWORD)
 * @param routerUrl              base URL; the document uses the DEV environment (https://api.tciexpress.in/api/DEV)
 * @param loginEndpoint          POST {user, password} -> JWT (24 h in the samples)
 * @param serviceabilityEndpoint GET ?Pincode=, one pincode
 * @param rateEndpoint           POST ShippingCostProcessOnMode
 * @param weightUnit             unit of productWeight / volumetricWeight: KG (assumed) or G - confirm with TCI
 * @param volumetricDivisor      cm3 per kg for volumetricWeight (L x W x H / divisor); 5000 assumed - confirm with TCI
 * @param fodFlag                fodFlag sent with every rate call; the document's sample sends "T" (meaning not documented)
 */
@ConfigurationProperties(prefix = "rate-aggregator.tci")
public record TciConfigProperties(
        String username,
        String password,
        String routerUrl,
        String loginEndpoint,
        String serviceabilityEndpoint,
        String rateEndpoint,
        String weightUnit,
        Integer volumetricDivisor,
        String fodFlag,
        Integer connectTimeoutSeconds,
        Integer readTimeoutSeconds) {

    public TciConfigProperties {
        weightUnit = weightUnit == null || weightUnit.isBlank() ? "KG" : weightUnit.trim().toUpperCase();
        volumetricDivisor = volumetricDivisor == null || volumetricDivisor <= 0 ? 5000 : volumetricDivisor;
        fodFlag = fodFlag == null || fodFlag.isBlank() ? "T" : fodFlag.trim();
        connectTimeoutSeconds = connectTimeoutSeconds == null ? 2 : connectTimeoutSeconds;
        readTimeoutSeconds = readTimeoutSeconds == null ? 6 : readTimeoutSeconds;
    }

    /** Credentials present? Without them the client answers UNKNOWN / PARTNER_NOT_CONFIGURED instead of calling TCI. */
    public boolean configured() {
        return notBlank(username) && notBlank(password) && notBlank(routerUrl);
    }

    /** true when TCI expects grams. */
    public boolean grams() {
        return "G".equals(weightUnit) || "GRAM".equals(weightUnit) || "GRAMS".equals(weightUnit);
    }

    private static boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }
}
