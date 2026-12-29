-- What institutions reported, kept apart from the person's own records. A line is stored here first, then
-- matched, and only then becomes a record in the ledger.
CREATE TABLE external_transactions
(
    id                       BINARY(16)     NOT NULL,
    tenant_id                BINARY(16)     NOT NULL,
    connection_id            BINARY(16)     NOT NULL,
    financial_account_id     BINARY(16)     NOT NULL,
    -- Made from the provider's ID or the line's content. The ID itself is not kept.
    source_hash              BINARY(32)     NOT NULL,
    -- Money out is negative.
    amount                   DECIMAL(24, 8) NOT NULL,
    currency                 VARCHAR(12)    NOT NULL,
    occurred_on              DATE           NOT NULL,
    description              VARCHAR(500)   NULL,
    reference                VARCHAR(120)   NULL,
    status                   VARCHAR(12)    NOT NULL,
    -- The first balance the institution gave already included this line, so recording it must not change the balance.
    in_opening_balance       BOOLEAN        NOT NULL DEFAULT FALSE,
    -- Set while the person has to decide.
    review_reason            VARCHAR(24)    NULL,
    suggested_transaction_id BINARY(16)     NULL,
    suggested_line_id        BINARY(16)     NULL,
    -- The record in the ledger, and what it says, once there is one.
    transaction_id           BINARY(16)     NULL,
    settled_amount           DECIMAL(24, 8) NULL,
    settled_on               DATE           NULL,
    -- Counts corrections, so that each is recorded once.
    revision                 SMALLINT       NOT NULL DEFAULT 0,
    -- The person kept the record although the institution withdrew the line.
    kept                     BOOLEAN        NOT NULL DEFAULT FALSE,
    first_seen_at            TIMESTAMP(6)   NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    last_seen_at             TIMESTAMP(6)   NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    CONSTRAINT pk_external_transactions PRIMARY KEY (id),
    CONSTRAINT uq_external_transactions_source UNIQUE (tenant_id, financial_account_id, source_hash),
    CONSTRAINT fk_external_transactions_connection FOREIGN KEY (tenant_id, connection_id)
        REFERENCES provider_connections (tenant_id, id),
    CONSTRAINT fk_external_transactions_account FOREIGN KEY (tenant_id, financial_account_id)
        REFERENCES financial_accounts (tenant_id, id),
    CONSTRAINT fk_external_transactions_transaction FOREIGN KEY (tenant_id, transaction_id)
        REFERENCES financial_transactions (tenant_id, id),
    CONSTRAINT chk_external_transactions_status CHECK (
        status IN ('PENDING', 'NEW', 'POSTED', 'MATCHED', 'TRANSFER', 'REMOVED', 'IGNORED')),
    CONSTRAINT chk_external_transactions_review CHECK (review_reason IN (
        'POSSIBLE_DUPLICATE', 'POSSIBLE_TRANSFER', 'POSSIBLE_REVERSAL', 'CHANGED', 'WITHDRAWN')),
    CONSTRAINT chk_external_transactions_amount CHECK (amount <> 0),
    CONSTRAINT chk_external_transactions_settled CHECK (
        (status IN ('POSTED', 'MATCHED', 'TRANSFER')) = (transaction_id IS NOT NULL)
        AND (transaction_id IS NULL) = (settled_amount IS NULL)
        AND (transaction_id IS NULL) = (settled_on IS NULL))
);

CREATE INDEX ix_external_transactions_day
    ON external_transactions (tenant_id, financial_account_id, occurred_on);
CREATE INDEX ix_external_transactions_open
    ON external_transactions (tenant_id, status, review_reason);
CREATE INDEX ix_external_transactions_transaction
    ON external_transactions (tenant_id, transaction_id);

-- Each balance an institution reported. It is compared with FINWATCH's balance and never replaces it.
CREATE TABLE external_balances
(
    id                   BINARY(16)     NOT NULL,
    tenant_id            BINARY(16)     NOT NULL,
    connection_id        BINARY(16)     NOT NULL,
    financial_account_id BINARY(16)     NOT NULL,
    current_balance      DECIMAL(24, 8) NOT NULL,
    available_balance    DECIMAL(24, 8) NULL,
    currency             VARCHAR(12)    NOT NULL,
    reported_at          TIMESTAMP(6)   NOT NULL,
    CONSTRAINT pk_external_balances PRIMARY KEY (id),
    CONSTRAINT fk_external_balances_connection FOREIGN KEY (tenant_id, connection_id)
        REFERENCES provider_connections (tenant_id, id),
    CONSTRAINT fk_external_balances_account FOREIGN KEY (tenant_id, financial_account_id)
        REFERENCES financial_accounts (tenant_id, id)
);

CREATE INDEX ix_external_balances_account
    ON external_balances (tenant_id, financial_account_id, reported_at);
CREATE INDEX ix_external_balances_reported ON external_balances (reported_at);

ALTER TABLE provider_connection_events
    DROP CHECK chk_provider_connection_events_type;
ALTER TABLE provider_connection_events
    ADD CONSTRAINT chk_provider_connection_events_type CHECK (event_type IN (
        'STARTED', 'AUTHORIZED', 'REFUSED', 'FAILED', 'ACCOUNTS_RECEIVED', 'ACCOUNTS_CHOSEN', 'DATA_RECEIVED',
        'UPDATE_FAILED', 'TOKEN_REFRESHED', 'PERMISSION_ENDED', 'REVOKED_AT_PROVIDER', 'NOTIFIED', 'DISCONNECTED',
        'LINE_DECIDED'));
