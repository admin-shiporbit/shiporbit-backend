-- =====================================================================
-- V22: SO_PINCODE_MASTER - every known pincode with its district (CITY_CODE) and state.
-- Answers "is this a real pincode and where is it?" for the website's pincode lookup when no partner lists the
-- pincode (e.g. 341020 after Amazon's list was corrected in V20). It says nothing about who serves it:
-- partner coverage stays in SO_PARTNER_PINCODE, live partners are checked by their APIs at quote time.
-- CITY_CODE uses the same convention as SO_PARTNER_PINCODE (district upper case, clusters DELHI_NCR, MUMBAI ...).
-- SOURCE = where the row came from (CHECKLIST_AMAZON_V13, XPRESSBEES_V13, AMAZON_V20, later INDIA_POST ...).
-- Data: V23 (generated).
-- =====================================================================
CREATE TABLE SO_PINCODE_MASTER
(
    PINCODE    VARCHAR(6)  NOT NULL,
    CITY_CODE  VARCHAR(30) NOT NULL,
    STATE_ID   INT         NOT NULL,
    SOURCE     VARCHAR(30) NOT NULL,
    CREATED_AT TIMESTAMP   NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT SO_PK_PINCODE_MASTER PRIMARY KEY (PINCODE),
    CONSTRAINT SO_FK_PINCODE_MASTER_STATE FOREIGN KEY (STATE_ID) REFERENCES SO_STATES (STATE_ID)
);
