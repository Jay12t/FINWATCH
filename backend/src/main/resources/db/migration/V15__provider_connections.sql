-- What FINWATCH can do with each institution. A name in the list is not a connection: only an ACTIVE
-- institution with a provider can be connected, and none is active yet.
ALTER TABLE country_institutions
    ADD COLUMN code               VARCHAR(80)  NULL,
    ADD COLUMN integration_status VARCHAR(24)  NOT NULL DEFAULT 'REGISTERED',
    ADD COLUMN provider_code      VARCHAR(40)  NULL,
    -- How the provider itself names the institution, when one provider serves several.
    ADD COLUMN provider_reference VARCHAR(120) NULL;

UPDATE country_institutions
SET code = TRIM(BOTH '-' FROM LOWER(REGEXP_REPLACE(name, '[^A-Za-z0-9]+', '-')));

ALTER TABLE country_institutions
    MODIFY COLUMN code VARCHAR(80) NOT NULL,
    ADD CONSTRAINT uq_country_institutions_code UNIQUE (country_code, code),
    ADD CONSTRAINT fk_country_institutions_provider
        FOREIGN KEY (provider_code) REFERENCES integration_providers (code),
    ADD CONSTRAINT chk_country_institutions_status CHECK (integration_status IN (
        'REGISTERED', 'IN_DEVELOPMENT', 'SANDBOX_AVAILABLE', 'PENDING_APPROVAL', 'ACTIVE', 'TEMPORARILY_UNAVAILABLE')),
    ADD CONSTRAINT chk_country_institutions_active CHECK (
        integration_status NOT IN ('ACTIVE', 'TEMPORARILY_UNAVAILABLE') OR provider_code IS NOT NULL);

-- Ecobank's own developer site offers a sandbox with balance and statement services. See
-- docs/architecture/ghana-institutions.md for what was checked for every institution, and when.
UPDATE country_institutions
SET integration_status = 'SANDBOX_AVAILABLE'
WHERE country_code = 'GH' AND name = 'Ecobank Ghana';

-- One person's link to one provider. Renewing it points it at the new consent.
CREATE TABLE provider_connections
(
    id                 BINARY(16)   NOT NULL,
    tenant_id          BINARY(16)   NOT NULL,
    user_id            BINARY(16)   NOT NULL,
    consent_id         BINARY(16)   NOT NULL,
    provider_code      VARCHAR(40)  NOT NULL,
    country_code       CHAR(2)      NOT NULL,
    institution_code   VARCHAR(80)  NOT NULL,
    status             VARCHAR(24)  NOT NULL DEFAULT 'PENDING',
    -- The provider's own name for this authorization, used to recognise its notifications. Not a secret.
    provider_reference VARCHAR(191) NULL,
    update_waiting     BOOLEAN      NOT NULL DEFAULT FALSE,
    busy_until         TIMESTAMP(6) NULL,
    last_synced_at     TIMESTAMP(6) NULL,
    last_error         VARCHAR(40)  NULL,
    created_at         TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    authorized_at      TIMESTAMP(6) NULL,
    ended_at           TIMESTAMP(6) NULL,
    open_marker        TINYINT GENERATED ALWAYS AS (IF(status = 'DISCONNECTED', NULL, 1)) STORED,
    CONSTRAINT pk_provider_connections PRIMARY KEY (id),
    CONSTRAINT uq_provider_connections_tenant_id UNIQUE (tenant_id, id),
    CONSTRAINT uq_provider_connections_one_open UNIQUE (tenant_id, user_id, provider_code, open_marker),
    CONSTRAINT fk_provider_connections_membership FOREIGN KEY (tenant_id, user_id)
        REFERENCES tenant_memberships (tenant_id, user_id),
    CONSTRAINT fk_provider_connections_consent FOREIGN KEY (tenant_id, consent_id)
        REFERENCES consents (tenant_id, id),
    CONSTRAINT fk_provider_connections_provider FOREIGN KEY (provider_code) REFERENCES integration_providers (code),
    CONSTRAINT fk_provider_connections_institution FOREIGN KEY (country_code, institution_code)
        REFERENCES country_institutions (country_code, code),
    CONSTRAINT chk_provider_connections_status CHECK (
        status IN ('PENDING', 'ACTIVE', 'NEEDS_RECONNECTING', 'DISCONNECTED')),
    CONSTRAINT chk_provider_connections_ended CHECK ((status = 'DISCONNECTED') = (ended_at IS NOT NULL))
);

CREATE INDEX ix_provider_connections_reference ON provider_connections (provider_code, provider_reference);

-- Provider tokens, encrypted with a key that is not in the database. The row goes when the permission ends.
CREATE TABLE provider_connection_secrets
(
    tenant_id     BINARY(16)    NOT NULL,
    connection_id BINARY(16)    NOT NULL,
    sealed_grant  VARCHAR(15000) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    updated_at    TIMESTAMP(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    CONSTRAINT pk_provider_connection_secrets PRIMARY KEY (tenant_id, connection_id),
    CONSTRAINT fk_provider_connection_secrets_connection FOREIGN KEY (tenant_id, connection_id)
        REFERENCES provider_connections (tenant_id, id)
);

-- One visit to the institution's own page. The state value itself is never stored.
CREATE TABLE provider_authorization_attempts
(
    state_hash      BINARY(32)   NOT NULL,
    tenant_id       BINARY(16)   NOT NULL,
    connection_id   BINARY(16)   NOT NULL,
    sealed_verifier VARCHAR(500) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    expires_at      TIMESTAMP(6) NOT NULL,
    CONSTRAINT pk_provider_authorization_attempts PRIMARY KEY (state_hash),
    CONSTRAINT fk_provider_authorization_attempts_connection FOREIGN KEY (tenant_id, connection_id)
        REFERENCES provider_connections (tenant_id, id)
);

-- Accounts the institution reported. FINWATCH tracks one only after the person chooses it.
CREATE TABLE linked_accounts
(
    id                   BINARY(16)     NOT NULL,
    tenant_id            BINARY(16)     NOT NULL,
    connection_id        BINARY(16)     NOT NULL,
    -- May be a full account number, so it is encrypted like a token.
    sealed_provider_id   VARCHAR(1000) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    name                 VARCHAR(100)   NOT NULL,
    account_type         VARCHAR(24)    NOT NULL,
    account_number_last4 CHAR(4)        NULL,
    currency             VARCHAR(12)    NOT NULL,
    chosen               BOOLEAN        NOT NULL DEFAULT FALSE,
    financial_account_id BINARY(16)     NULL,
    reported_balance     DECIMAL(24, 8) NULL,
    available_balance    DECIMAL(24, 8) NULL,
    balance_as_of        TIMESTAMP(6)   NULL,
    synced_through       DATE           NULL,
    CONSTRAINT pk_linked_accounts PRIMARY KEY (id),
    CONSTRAINT uq_linked_accounts_financial_account UNIQUE (tenant_id, financial_account_id),
    CONSTRAINT fk_linked_accounts_connection FOREIGN KEY (tenant_id, connection_id)
        REFERENCES provider_connections (tenant_id, id),
    CONSTRAINT fk_linked_accounts_financial_account FOREIGN KEY (tenant_id, financial_account_id)
        REFERENCES financial_accounts (tenant_id, id),
    CONSTRAINT chk_linked_accounts_last4 CHECK (
        account_number_last4 IS NULL OR account_number_last4 REGEXP '^[0-9]{4}$'),
    CONSTRAINT chk_linked_accounts_type CHECK (account_type IN ('BANK', 'MOBILE_MONEY', 'SAVINGS'))
);

-- Who did what to a connection, and what was received. Never a token, balance or transaction.
CREATE TABLE provider_connection_events
(
    id            BINARY(16)   NOT NULL,
    tenant_id     BINARY(16)   NOT NULL,
    connection_id BINARY(16)   NOT NULL,
    event_type    VARCHAR(32)  NOT NULL,
    details       JSON         NOT NULL,
    created_at    TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    CONSTRAINT pk_provider_connection_events PRIMARY KEY (id),
    CONSTRAINT fk_provider_connection_events_connection FOREIGN KEY (tenant_id, connection_id)
        REFERENCES provider_connections (tenant_id, id),
    CONSTRAINT chk_provider_connection_events_type CHECK (event_type IN (
        'STARTED', 'AUTHORIZED', 'REFUSED', 'FAILED', 'ACCOUNTS_RECEIVED', 'ACCOUNTS_CHOSEN', 'DATA_RECEIVED',
        'UPDATE_FAILED', 'TOKEN_REFRESHED', 'PERMISSION_ENDED', 'REVOKED_AT_PROVIDER', 'NOTIFIED', 'DISCONNECTED'))
);

CREATE INDEX ix_provider_connection_events_connection
    ON provider_connection_events (tenant_id, connection_id, created_at);

-- Notifications already handled, so that a repeated one does nothing.
CREATE TABLE provider_webhook_events
(
    provider_code VARCHAR(40)  NOT NULL,
    event_hash    BINARY(32)   NOT NULL,
    received_at   TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    CONSTRAINT pk_provider_webhook_events PRIMARY KEY (provider_code, event_hash),
    CONSTRAINT fk_provider_webhook_events_provider FOREIGN KEY (provider_code) REFERENCES integration_providers (code)
);

DELIMITER //

CREATE TRIGGER trg_provider_connections_stay_ended
BEFORE UPDATE ON provider_connections
FOR EACH ROW
BEGIN
    IF OLD.status = 'DISCONNECTED'
        OR NOT (NEW.tenant_id <=> OLD.tenant_id)
        OR NOT (NEW.user_id <=> OLD.user_id)
        OR NOT (NEW.provider_code <=> OLD.provider_code)
        OR NOT (NEW.institution_code <=> OLD.institution_code) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'A connection cannot change hands or be reopened';
    END IF;
END//

CREATE TRIGGER trg_provider_connection_events_no_update
BEFORE UPDATE ON provider_connection_events
FOR EACH ROW
BEGIN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Connection events are append-only';
END//

CREATE TRIGGER trg_provider_connection_events_no_delete
BEFORE DELETE ON provider_connection_events
FOR EACH ROW
BEGIN
    IF NOT (OLD.tenant_id <=> @finwatch_erasing_tenant) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Connection events are append-only';
    END IF;
END//

DELIMITER ;
