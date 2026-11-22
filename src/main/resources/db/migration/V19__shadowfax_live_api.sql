-- V19: Shadowfax moves from its rate card to the live rate calculator API (ShadowfaxPartnerClient, partner 8).
-- LivePartnerQuoteProvider already skips rate cards of live partners; this also retires the V18 card (DRAFT) in the DB
-- so nothing else (admin views, a future switch back) treats it as current. V18 zone rules are kept (unused, harmless).
UPDATE SO_RATE_CARD SET STATUS = 'RETIRED', UPDATED_AT = CURRENT_TIMESTAMP
WHERE STATUS IN ('ACTIVE', 'DRAFT')
  AND SERVICE_ID IN (SELECT ID FROM SO_RATE_SERVICE WHERE PARTNER_ID = 8);

UPDATE SO_RATE_SERVICE SET ENABLED = FALSE WHERE PARTNER_ID = 8;
