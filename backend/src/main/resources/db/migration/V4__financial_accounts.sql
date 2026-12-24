CREATE TABLE financial_accounts
(
    id                  BINARY(16)     NOT NULL,
    tenant_id           BINARY(16)     NOT NULL,
    name                VARCHAR(100)   NOT NULL,
    account_type        VARCHAR(24)    NOT NULL,
    provider_name       VARCHAR(120)  NULL,
    currency            VARCHAR(12)    NOT NULL,
    current_balance     DECIMAL(24, 8) NOT NULL,
    status              VARCHAR(16)    NOT NULL DEFAULT 'ACTIVE',
    include_in_tracking BOOLEAN        NOT NULL DEFAULT TRUE,
    created_at          TIMESTAMP(6)   NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at          TIMESTAMP(6)   NOT NULL DEFAULT CURRENT_TIMESTAMP(6)
                                      ON UPDATE CURRENT_TIMESTAMP(6),
    CONSTRAINT pk_financial_accounts PRIMARY KEY (id),
    CONSTRAINT fk_financial_accounts_tenant
        FOREIGN KEY (tenant_id) REFERENCES tenants (id),
    CONSTRAINT chk_financial_accounts_name CHECK (CHAR_LENGTH(TRIM(name)) > 0),
    CONSTRAINT chk_financial_accounts_type CHECK (
        account_type IN ('BANK', 'MOBILE_MONEY', 'CASH_WALLET', 'SAVINGS', 'INVESTMENT', 'CRYPTOCURRENCY')
    ),
    CONSTRAINT chk_financial_accounts_currency CHECK (
        CHAR_LENGTH(currency) BETWEEN 3 AND 12
        AND BINARY currency = BINARY UPPER(currency)
    ),
    CONSTRAINT chk_financial_accounts_status CHECK (status IN ('ACTIVE', 'INACTIVE', 'ARCHIVED'))
);

CREATE INDEX ix_financial_accounts_tenant_status
    ON financial_accounts (tenant_id, status);

CREATE INDEX ix_financial_accounts_tenant_tracking
    ON financial_accounts (tenant_id, include_in_tracking);
