-- What a person says they own. Prices are fetched when they are shown and never stored, and nothing
-- here touches the ledger: a holding is a record to follow, not money that moved.
CREATE TABLE investment_holdings
(
    id          BINARY(16)      NOT NULL,
    tenant_id   BINARY(16)      NOT NULL,
    kind        VARCHAR(16)     NOT NULL,
    symbol      VARCHAR(100)    NOT NULL,
    code        VARCHAR(40)     NOT NULL,
    name        VARCHAR(120)    NOT NULL,
    quantity    DECIMAL(28, 12) NOT NULL,
    amount_paid DECIMAL(24, 8)  NULL,
    currency    CHAR(3)         NOT NULL,
    created_at  TIMESTAMP(6)    NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at  TIMESTAMP(6)    NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    CONSTRAINT pk_investment_holdings PRIMARY KEY (id),
    -- One row per investment, so sending the same form twice cannot count it twice.
    CONSTRAINT uq_investment_holdings_symbol UNIQUE (tenant_id, kind, symbol),
    CONSTRAINT fk_investment_holdings_tenant FOREIGN KEY (tenant_id) REFERENCES tenants (id),
    CONSTRAINT chk_investment_holdings_kind CHECK (kind IN ('CRYPTO', 'GHANA_SHARE')),
    CONSTRAINT chk_investment_holdings_quantity CHECK (quantity > 0),
    CONSTRAINT chk_investment_holdings_amount_paid CHECK (amount_paid IS NULL OR amount_paid >= 0)
);
