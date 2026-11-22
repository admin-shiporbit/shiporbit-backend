-- =====================================================================
-- V18: Shadowfax (partner 8) contract rate card - zones A, C, E only. Card stays DRAFT (not quoted).
-- Source: Shadowfax/rates.docx ("Rate Card - Wallet user pricing", flat rate delivery charges, GST extra)
--   A Intracity Rs 39 | B Within 300 km Rs 49 | C Metro to metro Rs 59 | D More than 300 km Rs 59 | E Special Rs 69
--   No extra RTO charges, no COD handling charges.
-- Zones as given by the business on 2026-11-16:
--   A same city, B within 300 km, C metro to metro, D more than 300 km,
--   E special regions: Ladakh, J&K, "northern states", Kerala, Himachal Pradesh, Andaman & Nicobar.
--
-- NOT loaded yet (card is DRAFT until all of these are in; activate in a later migration, as V16 did for XpressBees):
--   * Zones B / D: need pincode distance, which the engine does not have. Lanes outside A/C/E -> ZONE_UNKNOWN.
--   * Weight: the card gives one flat price, no weight. ASSUMPTION: price covers 0.5 kg; MAX_WEIGHT_KG 0.5 so
--     heavier shipments are not quoted (never under-quoted) until Shadowfax gives the extra-weight rate.
--   * Pincodes: no Shadowfax rows in SO_PARTNER_PINCODE (every lane would be NOT_SERVICEABLE).
-- SHADOWFAX also stays in shiporbit.partners.disabled (application.yaml).
-- =====================================================================

-- ---- 1. Engine: SAME_CITY zone condition (intracity on CITY_CODE, no group) ----
ALTER TABLE SO_ZONE_RULE DROP CONSTRAINT SO_CK_ZONE_RULE_CONDITION;
ALTER TABLE SO_ZONE_RULE
    ADD CONSTRAINT SO_CK_ZONE_RULE_CONDITION CHECK (MATCH_CONDITION IN ('ANY', 'SAME_STATE', 'SAME_CITY', 'SAME_GROUP',
                                                                        'BOTH_IN', 'ORIGIN_IN', 'DEST_IN', 'EITHER_IN', 'PAIR'));
ALTER TABLE SO_ZONE_RULE DROP CONSTRAINT SO_CK_ZONE_RULE_GROUP;
ALTER TABLE SO_ZONE_RULE
    ADD CONSTRAINT SO_CK_ZONE_RULE_GROUP CHECK ((MATCH_CONDITION IN ('ANY', 'SAME_STATE', 'SAME_CITY')) = (GROUP_NAME IS NULL));

-- ---- 2. V8 sample data off (rows kept for history) ----
UPDATE SO_RATE_SERVICE SET ENABLED = FALSE WHERE PARTNER_ID = 8;
UPDATE SO_RATE_CARD
SET STATUS = 'RETIRED', EFFECTIVE_TO = DATE '2026-11-15', UPDATED_AT = CURRENT_TIMESTAMP
WHERE DATA_STATUS = 'SAMPLE'
  AND SERVICE_ID IN (SELECT ID FROM SO_RATE_SERVICE WHERE PARTNER_ID = 8);
-- Sample exact-pincode rows would override the rules below with zone keys of the sample card.
DELETE FROM SO_ZONE_MAP WHERE PARTNER_ID = 8;

-- ---- 3. Service + card ----
INSERT INTO SO_RATE_SERVICE (PARTNER_ID, SERVICE_CODE, SERVICE_NAME, PRICING_MODEL, MODE, ENABLED)
VALUES (8, 'SURFACE', 'Shadowfax Surface', 'ZONE_SLAB', 'SURFACE', TRUE);

-- ASSUMPTION: volumetric divisor 5000 (card gives none). RTO 0% of forward ("No extra RTO charges" read as free RTO).
INSERT INTO SO_RATE_CARD (SERVICE_ID, VERSION_LABEL, STATUS, DATA_STATUS, EFFECTIVE_FROM, EFFECTIVE_TO, VOLUMETRIC_DIVISOR, CFT_KG,
                          MIN_CHARGEABLE_WEIGHT_KG, MAX_WEIGHT_KG, MAX_DISTANCE_KM, MPS_RULE, RTO_RULE, RTO_PERCENT, MIN_BILL,
                          RATES_INCLUDE_GST, ROUNDING)
VALUES ((SELECT s.ID FROM SO_RATE_SERVICE s WHERE s.PARTNER_ID = 8 AND s.SERVICE_CODE = 'SURFACE'), 'SFX-2026-11', 'DRAFT', 'CONTRACT',
        DATE '2026-11-16', NULL, 5000, NULL, 0, 0.5, NULL, 'TOTAL', 'PERCENT_OF_FORWARD', 0, 0, FALSE, 'CEIL_STEP');

-- Flat price per zone for the first 0.5 kg (ASSUMPTION, see header). B and D are loaded so only zone rules are missing.
INSERT INTO SO_RATE_SLAB (RATE_CARD_ID, DIRECTION, LOCATION_KEY, UNIT, FROM_UNIT, TO_UNIT, FIRST_UNIT, FIRST_RATE, ADD_UNIT, ADD_RATE)
SELECT (SELECT c.ID FROM SO_RATE_CARD c JOIN SO_RATE_SERVICE s ON s.ID = c.SERVICE_ID
        WHERE s.PARTNER_ID = 8 AND s.SERVICE_CODE = 'SURFACE' AND c.VERSION_LABEL = 'SFX-2026-11'),
       'FORWARD', v.K, 'KG', 0, CAST(0.5 AS NUMERIC), CAST(0.5 AS NUMERIC), CAST(v.R AS NUMERIC), CAST(0.5 AS NUMERIC), 0
FROM (VALUES ('A', 39.00), ('B', 49.00), ('C', 59.00), ('D', 59.00), ('E', 69.00)) AS v(K, R);

-- COD: Rs 0 ("No COD handling charges", stored so 'not levied' is explicit)
INSERT INTO SO_RATE_CHARGE_RULE (RATE_CARD_ID, CHARGE_CODE, SEQ, CALC_TYPE, RATE_VALUE, FIXED_AMOUNT, MIN_AMOUNT, MAX_AMOUNT,
                                 BASE, BASE_CODES, TIER_FROM, TIER_TO, APPLIES_WHEN, DIRECTIONS)
SELECT (SELECT c.ID FROM SO_RATE_CARD c JOIN SO_RATE_SERVICE s ON s.ID = c.SERVICE_ID
        WHERE s.PARTNER_ID = 8 AND s.SERVICE_CODE = 'SURFACE' AND c.VERSION_LABEL = 'SFX-2026-11'),
       'COD', 40, 'FLAT', 0, 0, NULL, NULL, 'NONE', NULL, NULL, NULL, 'COD', 'FORWARD';

-- ---- 4. Zone groups ----
-- SPECIAL (by state). ASSUMPTION: "northern states" = the North-East (incl. Sikkim). Lakshadweep not listed -> not special.
INSERT INTO SO_ZONE_GROUP (PARTNER_ID, PRICING_MODEL, GROUP_NAME, STATE_ID, GROUP_VALUE)
SELECT 8, 'ZONE_SLAB', 'SPECIAL', (SELECT s.STATE_ID FROM SO_STATES s WHERE s.STATE_CODE = v.STATE_CODE), 'Y'
FROM (VALUES ('LA'), ('JK'), ('HP'), ('KL'), ('AN'),
             ('AR'), ('AS'), ('MN'), ('ML'), ('MZ'), ('NL'), ('TR'), ('SK')) AS v(STATE_CODE);

-- METRO (by city code). ASSUMPTION: the 6 usual metros - confirm Shadowfax's list (Pune / Ahmedabad?).
INSERT INTO SO_ZONE_GROUP (PARTNER_ID, PRICING_MODEL, GROUP_NAME, CITY_CODE, GROUP_VALUE)
VALUES (8, 'ZONE_SLAB', 'METRO', 'DELHI_NCR', 'Y'),
       (8, 'ZONE_SLAB', 'METRO', 'MUMBAI', 'Y'),
       (8, 'ZONE_SLAB', 'METRO', 'KOLKATA', 'Y'),
       (8, 'ZONE_SLAB', 'METRO', 'CHENNAI', 'Y'),
       (8, 'ZONE_SLAB', 'METRO', 'BENGALURU', 'Y'),
       (8, 'ZONE_SLAB', 'METRO', 'HYDERABAD', 'Y');

-- ---- 5. Zone rules (first match wins) ----
-- ASSUMPTION: intracity beats special (Kochi -> Kochi = A). Special applies on the destination only.
-- B (<= 300 km) and D (> 300 km) to follow at SEQ 40 / 50 once distance is available.
INSERT INTO SO_ZONE_RULE (PARTNER_ID, PRICING_MODEL, SEQ, MATCH_CONDITION, GROUP_NAME, LOCATION_KEY)
VALUES (8, 'ZONE_SLAB', 10, 'SAME_CITY', NULL, 'A'),
       (8, 'ZONE_SLAB', 20, 'DEST_IN', 'SPECIAL', 'E'),
       (8, 'ZONE_SLAB', 30, 'BOTH_IN', 'METRO', 'C');
