-- How far FINWATCH has checked each provider, and what proves it. Nothing can be connected unless both the
-- provider and its service for that one institution are in PRODUCTION. No provider is added here.
ALTER TABLE integration_providers
    ADD COLUMN stage        VARCHAR(16)  NOT NULL DEFAULT 'RESEARCH',
    -- BANK_PAGE: people sign in on the institution's own page. PROVIDER_PAGE: they type their bank login into
    -- the provider's window, which FINWATCH does not offer.
    ADD COLUMN sign_in_type VARCHAR(16)  NULL,
    ADD COLUMN evidence_url VARCHAR(500) NULL,
    ADD COLUMN checked_on   DATE         NULL,
    ADD CONSTRAINT chk_integration_providers_stage CHECK (
        stage IN ('UNSUPPORTED', 'RESEARCH', 'SANDBOX', 'UAT', 'PRODUCTION', 'SUSPENDED')),
    ADD CONSTRAINT chk_integration_providers_sign_in CHECK (sign_in_type IN ('BANK_PAGE', 'PROVIDER_PAGE')),
    ADD CONSTRAINT chk_integration_providers_evidence CHECK (
        stage <> 'PRODUCTION' OR (evidence_url IS NOT NULL AND checked_on IS NOT NULL
            AND (kind = 'IDENTITY_VERIFICATION' OR sign_in_type IS NOT NULL)));

-- Which providers can serve an institution. This replaces provider_code and provider_reference in
-- country_institutions, which allowed only one provider and are no longer read.
CREATE TABLE provider_institutions
(
    provider_code      VARCHAR(40)  NOT NULL,
    country_code       CHAR(2)      NOT NULL,
    institution_code   VARCHAR(80)  NOT NULL,
    -- How the provider itself names the institution.
    provider_reference VARCHAR(120) NULL,
    stage              VARCHAR(16)  NOT NULL DEFAULT 'RESEARCH',
    -- The lowest number that works is used.
    preference         SMALLINT     NOT NULL DEFAULT 100,
    evidence_url       VARCHAR(500) NULL,
    checked_on         DATE         NULL,
    CONSTRAINT pk_provider_institutions PRIMARY KEY (country_code, institution_code, provider_code),
    CONSTRAINT fk_provider_institutions_provider FOREIGN KEY (provider_code) REFERENCES integration_providers (code),
    CONSTRAINT fk_provider_institutions_institution FOREIGN KEY (country_code, institution_code)
        REFERENCES country_institutions (country_code, code),
    CONSTRAINT chk_provider_institutions_stage CHECK (
        stage IN ('UNSUPPORTED', 'RESEARCH', 'SANDBOX', 'UAT', 'PRODUCTION', 'SUSPENDED')),
    CONSTRAINT chk_provider_institutions_evidence CHECK (
        stage <> 'PRODUCTION' OR (evidence_url IS NOT NULL AND checked_on IS NOT NULL))
);

-- One consent for each institution, because one provider can serve several. Identity checks have none.
DROP TRIGGER trg_consents_only_end;

ALTER TABLE consents
    ADD COLUMN institution_country CHAR(2)     NULL,
    ADD COLUMN institution_code    VARCHAR(80) NULL,
    ADD CONSTRAINT fk_consents_institution FOREIGN KEY (institution_country, institution_code)
        REFERENCES country_institutions (country_code, code),
    ADD CONSTRAINT chk_consents_institution CHECK (
        (institution_country IS NULL) = (institution_code IS NULL)
        AND (institution_code IS NULL OR purpose = 'FINANCIAL_DATA_ACCESS'));

UPDATE consents consent JOIN provider_connections link
    ON link.tenant_id = consent.tenant_id AND link.consent_id = consent.id
SET consent.institution_country = link.country_code, consent.institution_code = link.institution_code;

ALTER TABLE consents
    ADD COLUMN institution_key VARCHAR(83)
        GENERATED ALWAYS AS (IF(institution_code IS NULL, '', CONCAT(institution_country, ':', institution_code))) STORED,
    ADD CONSTRAINT uq_consents_one_active_each
        UNIQUE (tenant_id, user_id, provider_code, purpose, institution_key, active_marker),
    DROP INDEX uq_consents_one_active;

-- One open connection for each institution, whichever provider serves it.
ALTER TABLE provider_connections
    ADD CONSTRAINT uq_provider_connections_open_institution
        UNIQUE (tenant_id, user_id, country_code, institution_code, open_marker),
    DROP INDEX uq_provider_connections_one_open;

ALTER TABLE linked_accounts
    -- Where the provider said to continue reading. Encrypted, because its content is the provider's own.
    ADD COLUMN sealed_position VARCHAR(4000) CHARACTER SET ascii COLLATE ascii_bin NULL;

DELIMITER //

-- As in V11, with the institution.
CREATE TRIGGER trg_consents_only_end
BEFORE UPDATE ON consents
FOR EACH ROW
BEGIN
    IF OLD.status <> 'ACTIVE'
        OR NEW.status NOT IN ('REVOKED', 'EXPIRED')
        OR NOT (NEW.id <=> OLD.id)
        OR NOT (NEW.tenant_id <=> OLD.tenant_id)
        OR NOT (NEW.user_id <=> OLD.user_id)
        OR NOT (NEW.provider_code <=> OLD.provider_code)
        OR NOT (NEW.institution_country <=> OLD.institution_country)
        OR NOT (NEW.institution_code <=> OLD.institution_code)
        OR NOT (NEW.purpose <=> OLD.purpose)
        OR NOT (NEW.policy_version <=> OLD.policy_version)
        OR NOT (NEW.granted_at <=> OLD.granted_at)
        OR NOT (NEW.expires_at <=> OLD.expires_at) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'A consent can only be revoked or expire';
    END IF;
    IF NEW.status = 'EXPIRED' AND OLD.expires_at > CURRENT_TIMESTAMP(6) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'This consent has not expired';
    END IF;
END//

DELIMITER ;
