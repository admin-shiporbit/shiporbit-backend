-- =====================================================================
-- V21: Amazon Shipping (4) - correct city/state of 9 pincodes set in V20.
-- V20 took city/state from XpressBees rows for some pincodes, including rows that V16 marks as
-- 'Location unknown' (XpressBees' serving hub, not the pincode's location). The generator now ignores
-- those 1,646 rows (gen_amazon_pincodes.py ... V16__xpressbees_activation.sql); values below are its output.
-- Only CITY_CODE / STATE_ID of these Amazon rows change; no rows added or removed. V20 is not edited.
-- =====================================================================

UPDATE SO_PARTNER_PINCODE SET CITY_CODE = 'UNNAO', STATE_ID = 26 WHERE PARTNER_ID = 4 AND PINCODE = '209715';   -- was KANPUR
UPDATE SO_PARTNER_PINCODE SET CITY_CODE = 'UNNAO', STATE_ID = 26 WHERE PARTNER_ID = 4 AND PINCODE = '209771';   -- was KANPUR
UPDATE SO_PARTNER_PINCODE SET CITY_CODE = 'UNNAO', STATE_ID = 26 WHERE PARTNER_ID = 4 AND PINCODE = '209857';   -- was KANPUR
UPDATE SO_PARTNER_PINCODE SET CITY_CODE = 'PRAYAGRAJ', STATE_ID = 26 WHERE PARTNER_ID = 4 AND PINCODE = '212210';   -- was KAUSHAMBI
UPDATE SO_PARTNER_PINCODE SET CITY_CODE = 'MORADABAD', STATE_ID = 26 WHERE PARTNER_ID = 4 AND PINCODE = '244009';   -- was JYOTIBA_PHULE_NAGAR
UPDATE SO_PARTNER_PINCODE SET CITY_CODE = 'DATIA', STATE_ID = 13 WHERE PARTNER_ID = 4 AND PINCODE = '475118';   -- was GWALIOR
UPDATE SO_PARTNER_PINCODE SET CITY_CODE = 'DURG', STATE_ID = 5 WHERE PARTNER_ID = 4 AND PINCODE = '490028';   -- was BHILAI
UPDATE SO_PARTNER_PINCODE SET CITY_CODE = 'DARJEELING', STATE_ID = 28 WHERE PARTNER_ID = 4 AND PINCODE = '734225';   -- was NAXALBARI
UPDATE SO_PARTNER_PINCODE SET CITY_CODE = 'CACHAR', STATE_ID = 3 WHERE PARTNER_ID = 4 AND PINCODE = '788814';   -- was SILCHAR
