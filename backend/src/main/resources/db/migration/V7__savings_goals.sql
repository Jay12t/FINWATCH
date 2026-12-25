CREATE TABLE savings_goals
(
    id                 BINARY(16)     NOT NULL,
    tenant_id          BINARY(16)     NOT NULL,
    name               VARCHAR(100)   NOT NULL,
    description        VARCHAR(500)   NULL,
    target_amount      DECIMAL(24, 8) NOT NULL,
    currency           VARCHAR(12)    NOT NULL,
    target_date        DATE           NOT NULL,
    funding_account_id BINARY(16)     NOT NULL,
    status             VARCHAR(12)    NOT NULL DEFAULT 'ACTIVE',
    completed_at       TIMESTAMP(6)   NULL,
    idempotency_key    VARCHAR(128)   NOT NULL,
    request_hash       BINARY(32)     NOT NULL,
    created_at         TIMESTAMP(6)   NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at         TIMESTAMP(6)   NOT NULL DEFAULT CURRENT_TIMESTAMP(6)
                                      ON UPDATE CURRENT_TIMESTAMP(6),
    CONSTRAINT pk_savings_goals PRIMARY KEY (id),
    CONSTRAINT uq_savings_goals_tenant_id_currency UNIQUE (tenant_id, id, currency),
    CONSTRAINT uq_savings_goals_idempotency UNIQUE (tenant_id, idempotency_key),
    CONSTRAINT fk_savings_goals_tenant
        FOREIGN KEY (tenant_id) REFERENCES tenants (id),
    CONSTRAINT fk_savings_goals_funding_account
        FOREIGN KEY (tenant_id, funding_account_id)
        REFERENCES financial_accounts (tenant_id, id),
    CONSTRAINT chk_savings_goals_name CHECK (CHAR_LENGTH(TRIM(name)) > 0),
    CONSTRAINT chk_savings_goals_target_amount CHECK (target_amount > 0),
    CONSTRAINT chk_savings_goals_status
        CHECK (status IN ('ACTIVE', 'PAUSED', 'COMPLETED', 'CANCELLED')),
    CONSTRAINT chk_savings_goals_completed_at
        CHECK ((status = 'COMPLETED') = (completed_at IS NOT NULL))
);

CREATE INDEX ix_savings_goals_tenant_status
    ON savings_goals (tenant_id, status, target_date);

-- Money set aside for a goal is held in a ledger account of its own. The composite foreign key
-- keeps that account in the goal's tenant and currency.
ALTER TABLE ledger_accounts
    ADD COLUMN savings_goal_id BINARY(16) NULL,
    ADD CONSTRAINT uq_ledger_accounts_savings_goal UNIQUE (tenant_id, savings_goal_id),
    ADD CONSTRAINT fk_ledger_accounts_savings_goal
        FOREIGN KEY (tenant_id, savings_goal_id, currency)
        REFERENCES savings_goals (tenant_id, id, currency),
    DROP CHECK chk_ledger_accounts_target,
    ADD CONSTRAINT chk_ledger_accounts_target CHECK (
        (financial_account_id IS NOT NULL
            AND system_account_code IS NULL
            AND savings_goal_id IS NULL
            AND account_class IN ('ASSET', 'LIABILITY'))
        OR
        (financial_account_id IS NULL
            AND system_account_code IN (
                'OPENING_EQUITY', 'INCOME', 'EXPENSE', 'CLEARING', 'BALANCE_ADJUSTMENT'
            )
            AND savings_goal_id IS NULL
            AND account_class IS NULL)
        OR
        (financial_account_id IS NULL
            AND system_account_code IS NULL
            AND savings_goal_id IS NOT NULL
            AND account_class = 'ASSET')
    );

DELIMITER //

CREATE TRIGGER trg_savings_goals_create_ledger
AFTER INSERT ON savings_goals
FOR EACH ROW
BEGIN
    INSERT INTO ledger_accounts
        (id, tenant_id, account_class, normal_side, currency, savings_goal_id)
    VALUES (UUID_TO_BIN(UUID(), 0), NEW.tenant_id, 'ASSET', 'DEBIT', NEW.currency, NEW.id);
END//

CREATE TRIGGER trg_ledger_accounts_freeze_savings_goal
BEFORE UPDATE ON ledger_accounts
FOR EACH ROW
BEGIN
    IF NOT (OLD.savings_goal_id <=> NEW.savings_goal_id) THEN
        SIGNAL SQLSTATE '45000'
            SET MESSAGE_TEXT = 'Ledger account identity is immutable';
    END IF;
END//

DELIMITER ;
