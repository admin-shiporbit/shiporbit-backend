package com.shiporbit.backend.rate.provider;

// Imports: partner client contract, error codes, Flow logging, engine records, MarginTaxPolicy, concurrency.
import com.shiporbit.backend.dto.Dimension;
import com.shiporbit.backend.error.ErrorCode;
import com.shiporbit.backend.logging.Flow;
import com.shiporbit.backend.exception.PartnerApiException;
import com.shiporbit.backend.rate.core.ChargeLine;
import com.shiporbit.backend.rate.core.QuoteRequest;
import com.shiporbit.backend.rate.core.QuoteResult;
import com.shiporbit.backend.rate.core.QuoteStatus;
import com.shiporbit.backend.rate.core.ShipmentPackage;
import com.shiporbit.backend.rate.dto.request.RequestParamRecord;
import com.shiporbit.backend.rate.dto.response.RateResponse;
import com.shiporbit.backend.rate.engine.MarginTaxPolicy;
import com.shiporbit.backend.rate.entity.ServiceMode;
import com.shiporbit.backend.rate.entity.ShipmentDirection;
import com.shiporbit.backend.rate.service.DeliveryPartnerClient;
import com.shiporbit.backend.rate.serviceability.Serviceability;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * Adapter: prices partners that have a live rate API through the existing DeliveryPartnerClient
 * implementations, and returns the same QuoteResult type as the rate-card calculators.
 * <ul>
 *   <li>Partners listed here are NOT priced from rate cards (RateQuoteService skips their services).</li>
 *   <li>Calls run in parallel on virtual threads with a timeout (shiporbit.rates.live-timeout-seconds, default 10).</li>
 *   <li>Margin and GST use MarginTaxPolicy, same as rate cards: margin on the partner's pre-tax amount
 *       (partner total - partner GST), then GST on (pre-tax + margin). The partner's own GST figure is replaced.</li>
 *   <li>Failures never drop a partner: they come back as Unavailable with a status and reason.</li>
 * </ul>
 */
// Spring bean.
@Component
// Step 3d: live partner APIs (Delhivery, Shree Maruti) -> same QuoteResult as rate cards.
public class LivePartnerQuoteProvider {

    // Logger.
    private static final Logger LOGGER = LoggerFactory.getLogger(LivePartnerQuoteProvider.class);

    /**
     * Live client partnerCode() -> SO_DELIVERY_PARTNER_LIST.ID. A partner may have several clients (one per service,
     * e.g. Delhivery B2C + B2B); each is quoted and shown separately, tagged with the client's serviceCode().
     * The ShreeMurti client is partner 13 (SHREE_MARUTI): same company, confirmed 2026-10-11.
     * UPS/DHL are not in the partner table, so they are not included here.
     */
    // Client code -> partner id in SO_DELIVERY_PARTNER_LIST:
    private static final Map<String, Integer> PARTNER_ID_BY_CLIENT_CODE = Map.of(
            // Delhivery = 1: B2B (LTL API) and B2C (express-parcel API), every weight, both shown,
            "delhivery", 1,
            "delhivery-b2c", 1,
            // Shree Maruti = 13,
            "ShreeMaruti", 13,
            // Ekart = 10 (Ekart Elite API; its rate card is retired in V17),
            "ekart", 10,
            // XpressBees = 14: B2C API every weight, shown next to the XB-B2B rate card (replacesRateCards = false),
            "xpressbees", 14,
            // Shadowfax = 8: B2C rate calculator API up to 5 kg (SFX-2026-11 card retired in V19); B2B above 5 kg not built yet.
            "shadowfax", 8,
            // TCI Express = 9: ShippingCostProcessOnMode API, every weight (TCI had no ACTIVE rate card).
            "tci", 9);

    /** Default service code shown for live results (clients override DeliveryPartnerClient.serviceCode()). */
    public static final String SERVICE_CODE = "LIVE_API";

    // Delhivery payment_mode values: "prepaid" confirmed; "cod" accepted (2026-10-11, needs cod_amount).
    // Delhivery payment_mode prepaid.
    private static final String DELHIVERY_PAYMENT_PREPAID = "prepaid";
    // Delhivery payment_mode cod.
    private static final String DELHIVERY_PAYMENT_COD = "cod";
    // kg -> g.
    private static final BigDecimal GRAMS_PER_KG = BigDecimal.valueOf(1000);

    /** One registered live client and its partner id. */
    record LiveService(int partnerId, DeliveryPartnerClient client) { }

    // Registered live clients, in registration order.
    private final List<LiveService> services = new ArrayList<>();
    // Same margin + GST policy as rate cards.
    private final MarginTaxPolicy marginTaxPolicy;
    // Per-partner timeout (shiporbit.rates.live-timeout-seconds, default 10).
    private final long timeoutSeconds;
    // Delhivery freight mode (shiporbit.rates.delhivery-freight-mode, default fod).
    private final String delhiveryFreightMode;
    // One virtual thread per partner call.
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    // Spring injects every DeliveryPartnerClient bean (Delhivery B2B/B2C, ShreeMurti, Ekart, ...), the policy
    public LivePartnerQuoteProvider(List<DeliveryPartnerClient> clients, MarginTaxPolicy marginTaxPolicy,
                                    // and the timeout
                                    @Value("${shiporbit.rates.live-timeout-seconds:10}") long timeoutSeconds,
                                    // and freight mode from application.yaml.
                                    @Value("${shiporbit.rates.delhivery-freight-mode:fod}") String delhiveryFreightMode) {
        // For each client:
        for (DeliveryPartnerClient client : clients) {
            // its partner id (null for UPS / DHL - not in the partner table).
            Integer partnerId = PARTNER_ID_BY_CLIENT_CODE.get(client.partnerCode());
            // Known partner?
            if (partnerId != null) {
                // Register it.
                services.add(new LiveService(partnerId, client));
            }
        }
        // Stable order: partner id, then service code (Spring's bean order is not guaranteed).
        services.sort(Comparator.comparingInt(LiveService::partnerId).thenComparing(l -> l.client().serviceCode()));
        // Store policy.
        this.marginTaxPolicy = marginTaxPolicy;
        // Store timeout.
        this.timeoutSeconds = timeoutSeconds;
        // Store freight mode.
        this.delhiveryFreightMode = delhiveryFreightMode;
        // Startup log: which partner ids / services are live.
        LOGGER.info("Live rate APIs: {}", services.stream()
                .map(l -> l.partnerId() + "/" + l.client().serviceCode()).toList());
    }

    /**
     * Partner ids whose live API replaces their rate cards for every weight (no liveMaxWeightKg, replacesRateCards).
     * XpressBees (B2C API + B2B card) and weight-limited partners are not included: their pincode rows are still used.
     */
    // Used by PincodeLookupService.
    public Set<Integer> livePartnerIds() {
        return services.stream()
                .filter(l -> l.client().replacesRateCards() && l.client().liveMaxWeightKg().isEmpty())
                .map(LiveService::partnerId)
                .collect(Collectors.toUnmodifiableSet());
    }

    /** Partner ids whose rate-card services are skipped for this request: a card-replacing live client takes this weight. */
    // Used in Step 3a: ids whose rate cards are skipped for this request.
    public Set<Integer> livePartnerIds(QuoteRequest request) {
        return services.stream()
                .filter(l -> l.client().replacesRateCards() && handlesWeight(l.client(), request))
                .map(LiveService::partnerId)
                .collect(Collectors.toUnmodifiableSet());
    }

    /**
     * Limit weight within the client's live limit (inclusive)? No limit = always.
     * Limit weight = total dead weight, or chargeable weight (max of dead, volume / divisor) when the client sets
     * liveLimitVolumetricDivisor() (Shadowfax).
     */
    static boolean handlesWeight(DeliveryPartnerClient client, QuoteRequest request) {
        // No limit -> always.
        if (client.liveMaxWeightKg().isEmpty()) {
            return true;
        }
        // Total dead weight of all packages, kg.
        BigDecimal deadWeightKg = request.packages().stream()
                .map(ShipmentPackage::totalDeadWeightKg)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        // Chargeable (if the client asks for it) or dead weight.
        BigDecimal limitWeightKg = client.liveLimitVolumetricDivisor()
                .filter(divisor -> divisor.signum() > 0)
                .map(divisor -> deadWeightKg.max(request.packages().stream()
                        .map(ShipmentPackage::totalVolumeCm3)
                        .reduce(BigDecimal.ZERO, BigDecimal::add)
                        .divide(divisor, 3, RoundingMode.HALF_UP)))
                .orElse(deadWeightKg);
        // Weight <= limit.
        return limitWeightKg.compareTo(client.liveMaxWeightKg().get()) <= 0;
    }

    /**
     * Quotes every live service allowed by the request's partners filter, in parallel.
     * @param partnerNames SO_DELIVERY_PARTNER_LIST id -> name (used for the filter and the response)
     * @param partnerAllowed partner name -> may be quoted (shiporbit.partners.enabled); others are not called at all
     */
    // Step 3d entry (called from RateQuoteService.quoteAll).
    public List<QuoteResult> quote(QuoteRequest request, Map<Integer, String> partnerNames,
                                   Predicate<String> partnerAllowed) {
        // Services to call: asked for in the request, allowed by shiporbit.partners, within the live weight limit.
        List<LiveService> selected = services.stream()
                .filter(l -> {
                    String name = partnerNames.getOrDefault(l.partnerId(), l.client().partnerName());
                    return request.includesPartner(name) && partnerAllowed.test(name) && handlesWeight(l.client(), request);
                })
                .toList();
        // None selected?
        if (selected.isEmpty()) {
            // Log
            Flow.step(LOGGER, "Live partner APIs: none selected (request partners filter / shiporbit.partners / live weight limit)");
            // and return no results.
            return List.of();
        }

        // Results of the live calls.
        List<QuoteResult> results = new ArrayList<>();
        // Nested Flow scope for the parallel calls.
        try (Flow.Scope ignored = Flow.begin(LOGGER, "Live partner APIs: {} service(s) in parallel, timeout {}s",
                selected.size(), timeoutSeconds)) {
            // Pending results, same order as selected.
            List<Future<List<QuoteResult>>> futures = new ArrayList<>();
            // Reserved log branches (keep step numbers stable across threads), same order.
            List<Flow.Branch> branches = new ArrayList<>();
            // For each selected service:
            for (LiveService l : selected) {
                // its name,
                String name = partnerNames.getOrDefault(l.partnerId(), l.client().partnerName());
                // reserve a step number for it (e.g. 3d1, 3d2),
                Flow.Branch branch = Flow.branch(LOGGER, "{} {}: live quote started", name, l.client().serviceCode());
                branches.add(branch);
                // submit the call on a virtual thread, inside the branch (MDC trace_id + step carried to the thread):
                futures.add(executor.submit(() -> {
                    try (Flow.Scope s = branch.enter()) {
                        // serviceability check -> rate call -> margin + GST.
                        return quoteOne(request, l.partnerId(), name, l.client());
                    }
                }));
            }
            // Then wait for each one, in order (timeout / failure lines logged under that service's step):
            for (int i = 0; i < selected.size(); i++) {
                LiveService l = selected.get(i);
                try (Flow.Scope s = branches.get(i).enter()) {
                    results.addAll(await(futures.get(i), l.partnerId(),
                            partnerNames.getOrDefault(l.partnerId(), l.client().partnerName()), l.client().serviceCode()));
                }
            }
            // Count priced.
            long priced = results.stream().filter(r -> r instanceof QuoteResult.Priced).count();
            // Log summary.
            Flow.step(LOGGER, "Live partner APIs done: {} priced, {} unavailable", priced, results.size() - priced);
        }
        // Back to RateQuoteService.
        return results;
    }

    // One live partner, runs on a virtual thread.
    private List<QuoteResult> quoteOne(QuoteRequest request, Integer partnerId, String name, DeliveryPartnerClient client) {
        // Only FORWARD supported (compare always sends FORWARD).
        if (request.direction() != ShipmentDirection.FORWARD) {
            // -> Unavailable otherwise.
            return List.of(unavailable(partnerId, name, client.serviceCode(), QuoteStatus.RATE_UNAVAILABLE,
                    "Live API quotes FORWARD shipments only"));
        }
        // Only one package line supported (compare always sends one).
        if (request.packages().size() != 1) {
            // -> Unavailable otherwise.
            return List.of(unavailable(partnerId, name, client.serviceCode(), QuoteStatus.VALIDATION_ERROR,
                    "Live API supports one package type per request (same box size); got " + request.packages().size()));
        }

        // QuoteRequest -> client request (grams, pincodes, dimensions, payment mode, invoice value, options).
        RequestParamRecord params = toRequestParams(request, client.partnerCode());
        // Start timer.
        long t0 = System.nanoTime();
        // Serviceability answer.
        Serviceability serviceability;
        // Nested step: serviceability check.
        try (Flow.Scope s = Flow.begin(LOGGER, "{}: serviceability check {} -> {} ({} g, {})", name,
                params.sourcePinCode(), params.destinationPinCode(), params.weight(), request.paymentMode())) {
            // Partner client's own serviceability API (cached 12 h in ServiceabilityCache). Delhivery: B2C pin-codes API (< 20 kg) or B2B pincode-service; Shree Maruti: ecomm serviceability.
            serviceability = client.checkServiceability(params);
        }
        // Elapsed ms.
        long serviceabilityMs = (System.nanoTime() - t0) / 1_000_000;
        // Decide on the answer:
        switch (serviceability.status()) {
            // NOT_SERVICEABLE:
            case NOT_SERVICEABLE -> {
                // log warning
                Flow.stepWarn(LOGGER, "{}: NOT_SERVICEABLE [{}] {} ({} ms) - rate not fetched", name,
                        code(serviceability.errorCode()), serviceability.reason(), serviceabilityMs);
                // -> Unavailable NOT_SERVICEABLE with the partner's error code; rate API is NOT called.
                return List.of(unavailable(partnerId, name, client.serviceCode(), QuoteStatus.NOT_SERVICEABLE,
                        serviceability.errorCode(), serviceability.reason()));
            }
            // Strict: rates are fetched only when both pincodes are confirmed serviceable.
            // UNKNOWN (serviceability API error / unreadable answer) -> no rate call, partner shown as unavailable.
            // UNKNOWN (API error / unreadable answer):
            case UNKNOWN -> {
                // log warning
                Flow.stepWarn(LOGGER, "{}: serviceability NOT CONFIRMED [{}] {} ({} ms) - rate not fetched", name,
                        code(serviceability.errorCode()), serviceability.reason(), serviceabilityMs);
                // -> Unavailable PARTNER_API_ERROR (SO-SVC "serviceability unconfirmed" when no specific code); rate API NOT called.
                return List.of(unavailable(partnerId, name, client.serviceCode(), QuoteStatus.PARTNER_API_ERROR,
                        serviceability.errorCode() == null ? ErrorCode.SERVICEABILITY_UNCONFIRMED : serviceability.errorCode(),
                        "Serviceability could not be confirmed: " + serviceability.reason()));
            }
            // SERVICEABLE: log and continue.
            case SERVICEABLE -> Flow.step(LOGGER, "{}: SERVICEABLE ({}) ({} ms)", name, serviceability.reason(), serviceabilityMs);
        }
        // Start rate timer.
        long t1 = System.nanoTime();
        // Partner's options (one for most partners; every XpressBees B2C option).
        List<DeliveryPartnerClient.RateOption> options;
        // Nested step: rate call.
        try (Flow.Scope s = Flow.begin(LOGGER, "{} {}: fetching rate", name, client.serviceCode())) {
            // Partner client's rate API. Errors throw PartnerApiException.
            options = client.getRates(params);
        }
        // Each option -> Priced (lines + ShipOrbit margin + GST).
        List<QuoteResult> priced = new ArrayList<>();
        for (DeliveryPartnerClient.RateOption option : options) {
            QuoteResult.Priced p = toPriced(partnerId, name, client.serviceCode(), option);
            Flow.step(LOGGER, "{} {}{}: priced - partner total {} (GST {}), customer total {} ({} ms)", name,
                    client.serviceCode(), option.name() == null ? "" : " / " + option.name(), option.rate().finalFreight(),
                    option.rate().gst(), p.total(), (System.nanoTime() - t1) / 1_000_000);
            priced.add(p);
        }
        // Return to the waiting thread.
        return priced;
    }

    // Wait for one partner's future.
    private List<QuoteResult> await(Future<List<QuoteResult>> future, Integer partnerId, String name, String serviceCode) {
        // Try:
        try {
            // block up to the timeout.
            return future.get(timeoutSeconds, TimeUnit.SECONDS);
        // Too slow:
        } catch (TimeoutException e) {
            // cancel (interrupts the virtual thread),
            future.cancel(true);
            // log warning,
            Flow.stepWarn(LOGGER, "{}: timed out after {}s [{}]", name, timeoutSeconds, ErrorCode.PARTNER_TIMEOUT.code());
            // -> Unavailable PARTNER_API_ERROR / PARTNER_TIMEOUT.
            return List.of(unavailable(partnerId, name, serviceCode, QuoteStatus.PARTNER_API_ERROR, ErrorCode.PARTNER_TIMEOUT,
                    "Partner API timed out after " + timeoutSeconds + "s"));
        // Interrupted while waiting:
        } catch (InterruptedException e) {
            // restore interrupt flag,
            Thread.currentThread().interrupt();
            // cancel,
            future.cancel(true);
            // -> Unavailable.
            return List.of(unavailable(partnerId, name, serviceCode, QuoteStatus.PARTNER_API_ERROR, "Interrupted while waiting for partner API"));
        // The call threw:
        } catch (ExecutionException e) {
            // Deliberate recovery boundary: one partner's failure must not fail the whole quote.
            // real exception.
            Throwable cause = e.getCause();
            // Known partner API error (HTTP error, bad body ...)?
            if (cause instanceof PartnerApiException pae) {
                // log with its error code and HTTP status,
                Flow.stepWarn(LOGGER, "{}: failed [{}] (HTTP {}): {}", name, pae.errorCode().code(), pae.httpStatus(), pae.getMessage());
                // -> Unavailable with that code.
                return List.of(unavailable(partnerId, name, serviceCode, QuoteStatus.PARTNER_API_ERROR, pae.errorCode(), pae.getMessage()));
            }
            // Anything else: log with stack trace,
            Flow.stepError(LOGGER, "{}: unexpected error [{}]", name, ErrorCode.INTERNAL_ERROR.code(), cause);
            // -> Unavailable INTERNAL_ERROR (one partner never fails the whole quote).
            return List.of(unavailable(partnerId, name, serviceCode, QuoteStatus.PARTNER_API_ERROR, ErrorCode.INTERNAL_ERROR,
                    "Unexpected error from partner API: " + cause.getClass().getSimpleName()));
        }
    }

    // ---- mapping ----

    /** QuoteRequest -> the existing live-client request. Weight is sent in grams (clients' contract). */
    // QuoteRequest -> RequestParamRecord.
    private RequestParamRecord toRequestParams(QuoteRequest request, String clientCode) {
        // The single package.
        ShipmentPackage p = request.packages().get(0);
        // Dimension DTO:
        Dimension dimension = new Dimension();
        // length cm,
        dimension.setLength(p.lengthCm().doubleValue());
        // width cm,
        dimension.setWidth(p.widthCm().doubleValue());
        // height cm,
        dimension.setHeight(p.heightCm().doubleValue());
        // box count.
        dimension.setBoxCount(p.count());

        // Total dead weight in grams.
        double weightGrams = p.totalDeadWeightKg().multiply(GRAMS_PER_KG).doubleValue();
        // Is this the Delhivery client?
        boolean isDelhivery = clientCode.startsWith("delhivery");   // B2B (LTL) and B2C clients

        // Partner-specific options; each client reads only its own keys and ignores the rest.
        //   ShreeMurti: cod, deliveryMode, insuranceAmount.  Delhivery: codAmount (sent as cod_amount when COD).
        // Options map read by each client:
        Map<String, Object> partnerOptions = Map.of(
                // COD flag,
                "cod", request.isCod(),
                // delivery mode,
                "deliveryMode", "SURFACE",
                // insurance (declared) value,
                "insuranceAmount", request.declaredValue().doubleValue(),
                // COD amount.
                "codAmount", request.codAmount().doubleValue());

        // Build the client request:
        return new RequestParamRecord(
                // weight (g),
                weightGrams,
                // origin pincode,
                request.originPincode(),
                // destination pincode,
                request.destinationPincode(),
                // dimensions,
                dimension,
                // cheque payment: no,
                false,                                                  // chequePayment
                // Delhivery payment mode (cod / prepaid), others null,
                isDelhivery ? (request.isCod() ? DELHIVERY_PAYMENT_COD : DELHIVERY_PAYMENT_PREPAID) : null,
                // invoice value,
                request.declaredValue().doubleValue(),                  // invoice amount
                // Delhivery freight mode, others null,
                isDelhivery ? delhiveryFreightMode : null,
                // ROV insurance: no,
                false,                                                  // rov_insurance: real Delhivery curl sent false (see change.md)
                // options.
                partnerOptions);
    }

    /** RateResponse -> Priced. Lines reconcile to the partner's pre-tax total; any gap goes to ADJUSTMENT. */
    // Partner answer -> Priced.
    private QuoteResult.Priced toPriced(Integer partnerId, String name, String serviceCode,
                                        DeliveryPartnerClient.RateOption option) {
        // Partner answer of this option.
        RateResponse rate = option.rate();
        // Pre-tax lines.
        List<ChargeLine> lines = new ArrayList<>();
        // BASE = partner base freight (0 when missing).
        lines.add(new ChargeLine(ChargeLine.BASE, nz(rate.baseFreight())));
        // Fuel hike (if non-zero).
        addIfNonZero(lines, "FUEL_HIKE", rate.fuelHike());
        // Fuel surcharge.
        addIfNonZero(lines, "FUEL_SURCHARGE", rate.surcharge());
        // ROV insurance.
        addIfNonZero(lines, "ROV", rate.insuranceRov());
        // ODA.
        addIfNonZero(lines, "ODA", rate.odaCharge());
        // Handling.
        addIfNonZero(lines, "HANDLING", rate.handlingCharges());

        // Partner pre-tax total = partner final total - partner GST.
        BigDecimal partnerPreTax = nz(rate.finalFreight()).subtract(nz(rate.gst()));
        // Sum of itemised lines.
        BigDecimal itemised = lines.stream().map(ChargeLine::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        // Unexplained difference -> ADJUSTMENT line, so lines = partner pre-tax.
        addIfNonZero(lines, "ADJUSTMENT", partnerPreTax.subtract(itemised));

        // ShipOrbit margin on pre-tax, then GST on (pre-tax + margin). Partner's GST figure is replaced by ours.
        MarginTaxPolicy.Totals totals = marginTaxPolicy.apply(lines);
        // Priced: id, name, service code, option mode, no data status, version "LIVE_API",
        return new QuoteResult.Priced(partnerId, name, serviceCode, option.mode(), null, SERVICE_CODE,
                // no zone / weights / slab, lines incl. MARGIN + GST, taxable, GST, total.
                null, null, null, null, totals.lines(), totals.taxableAmount(), totals.gst(), totals.total(), option.name());
    }

    // Error code for logs.
    private static String code(ErrorCode c) {
        // "-" when none.
        return c == null ? "-" : c.code();
    }

    // Add a line only when non-zero.
    private static void addIfNonZero(List<ChargeLine> lines, String code, BigDecimal amount) {
        // Non-null and non-zero?
        if (amount != null && amount.signum() != 0) {
            // Add.
            lines.add(new ChargeLine(code, amount));
        }
    }

    // null -> 0.
    private static BigDecimal nz(BigDecimal v) {
        // Return.
        return v == null ? BigDecimal.ZERO : v;
    }

    // Unavailable without an error code
    private static QuoteResult.Unavailable unavailable(Integer partnerId, String name, String serviceCode, QuoteStatus status,
                                                       String reason) {
        // (code derived from the status).
        return unavailable(partnerId, name, serviceCode, status, null, reason);
    }

    // Unavailable with an error code:
    private static QuoteResult.Unavailable unavailable(Integer partnerId, String name, String serviceCode, QuoteStatus status,
                                                       ErrorCode errorCode, String reason) {
        // LIVE_API / SURFACE, status, reason,
        return new QuoteResult.Unavailable(partnerId, name, serviceCode, ServiceMode.SURFACE, null, status, reason,
                // code string (null -> derived from status in QuoteResult.Unavailable).
                errorCode == null ? null : errorCode.code());
    }

    // On app shutdown:
    @PreDestroy
    void shutdown() {
        // stop the executor.
        executor.shutdownNow();
    }
}
