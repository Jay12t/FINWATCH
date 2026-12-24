ALTER TABLE financial_accounts
    ADD COLUMN account_class VARCHAR(12) NOT NULL DEFAULT 'ASSET',
    ADD CONSTRAINT chk_financial_accounts_account_class
        CHECK (account_class IN ('ASSET', 'LIABILITY')),
    ADD CONSTRAINT uq_financial_accounts_tenant_id UNIQUE (tenant_id, id);

ALTER TABLE tenant_memberships
    ADD CONSTRAINT uq_tenant_memberships_tenant_user UNIQUE (tenant_id, user_id);

CREATE TABLE ledger_accounts
(
    id                   BINARY(16)   NOT NULL,
    tenant_id            BINARY(16)   NOT NULL,
    account_class        VARCHAR(12)  NULL,
    normal_side          VARCHAR(6)   NOT NULL,
    currency             VARCHAR(12)  NOT NULL,
    financial_account_id BINARY(16)  NULL,
    system_account_code  VARCHAR(32) NULL,
    created_at           TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at           TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6)
                                      ON UPDATE CURRENT_TIMESTAMP(6),
    CONSTRAINT pk_ledger_accounts PRIMARY KEY (id),
    CONSTRAINT uq_ledger_accounts_tenant_id UNIQUE (tenant_id, id),
    CONSTRAINT uq_ledger_accounts_tenant_id_currency UNIQUE (tenant_id, id, currency),
    CONSTRAINT uq_ledger_accounts_financial_account UNIQUE (tenant_id, financial_account_id),
    CONSTRAINT uq_ledger_accounts_system_code_currency
        UNIQUE (tenant_id, system_account_code, currency),
    CONSTRAINT fk_ledger_accounts_tenant
        FOREIGN KEY (tenant_id) REFERENCES tenants (id),
    CONSTRAINT fk_ledger_accounts_financial_account
        FOREIGN KEY (tenant_id, financial_account_id)
        REFERENCES financial_accounts (tenant_id, id),
    CONSTRAINT chk_ledger_accounts_target CHECK (
        (financial_account_id IS NOT NULL
            AND system_account_code IS NULL
            AND account_class IN ('ASSET', 'LIABILITY'))
        OR
        (financial_account_id IS NULL
            AND system_account_code IN (
                'OPENING_EQUITY', 'INCOME', 'EXPENSE', 'CLEARING', 'BALANCE_ADJUSTMENT'
            )
            AND account_class IS NULL)
    ),
    CONSTRAINT chk_ledger_accounts_normal_side CHECK (
        normal_side IN ('DEBIT', 'CREDIT')
        AND (
            (account_class = 'ASSET' AND normal_side = 'DEBIT')
            OR (account_class = 'LIABILITY' AND normal_side = 'CREDIT')
            OR account_class IS NULL
        )
    ),
    CONSTRAINT chk_ledger_accounts_currency CHECK (
        CHAR_LENGTH(currency) BETWEEN 3 AND 12
        AND CAST(currency AS BINARY) = CAST(UPPER(currency) AS BINARY)
    )
);

CREATE INDEX ix_ledger_accounts_tenant_class
    ON ledger_accounts (tenant_id, account_class);

CREATE TABLE transaction_categories
(
    id         BINARY(16)   NOT NULL,
    tenant_id  BINARY(16)   NOT NULL,
    name       VARCHAR(100) NOT NULL,
    kind       VARCHAR(8)   NOT NULL,
    status     VARCHAR(12)  NOT NULL DEFAULT 'ACTIVE',
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6)
                            ON UPDATE CURRENT_TIMESTAMP(6),
    CONSTRAINT pk_transaction_categories PRIMARY KEY (id),
    CONSTRAINT uq_transaction_categories_tenant_id UNIQUE (tenant_id, id),
    CONSTRAINT uq_transaction_categories_tenant_kind_name UNIQUE (tenant_id, kind, name),
    CONSTRAINT fk_transaction_categories_tenant
        FOREIGN KEY (tenant_id) REFERENCES tenants (id),
    CONSTRAINT chk_transaction_categories_name CHECK (CHAR_LENGTH(TRIM(name)) > 0),
    CONSTRAINT chk_transaction_categories_kind CHECK (kind IN ('INCOME', 'EXPENSE')),
    CONSTRAINT chk_transaction_categories_status CHECK (status IN ('ACTIVE', 'ARCHIVED'))
);

CREATE INDEX ix_transaction_categories_tenant_status
    ON transaction_categories (tenant_id, status);

CREATE TABLE financial_transactions
(
    id                         BINARY(16)    NOT NULL,
    tenant_id                  BINARY(16)    NOT NULL,
    transaction_type           VARCHAR(24)   NOT NULL,
    status                     VARCHAR(12)   NOT NULL DEFAULT 'DRAFT',
    description                VARCHAR(500)  NOT NULL,
    occurred_at                DATETIME(6)   NOT NULL,
    posted_at                  TIMESTAMP(6)  NULL,
    actor_id                   BINARY(16)    NULL,
    category_id                BINARY(16)    NULL,
    external_reference         VARCHAR(160)  NULL,
    idempotency_key            VARCHAR(128)  NOT NULL,
    request_hash               BINARY(32)    NOT NULL,
    reversal_of_transaction_id BINARY(16)    NULL,
    created_at                 TIMESTAMP(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at                 TIMESTAMP(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6)
                                             ON UPDATE CURRENT_TIMESTAMP(6),
    CONSTRAINT pk_financial_transactions PRIMARY KEY (id),
    CONSTRAINT uq_financial_transactions_tenant_id UNIQUE (tenant_id, id),
    CONSTRAINT uq_financial_transactions_idempotency UNIQUE (tenant_id, idempotency_key),
    CONSTRAINT uq_financial_transactions_reversal UNIQUE (tenant_id, reversal_of_transaction_id),
    CONSTRAINT fk_financial_transactions_tenant
        FOREIGN KEY (tenant_id) REFERENCES tenants (id),
    CONSTRAINT fk_financial_transactions_actor
        FOREIGN KEY (tenant_id, actor_id)
        REFERENCES tenant_memberships (tenant_id, user_id),
    CONSTRAINT fk_financial_transactions_category
        FOREIGN KEY (tenant_id, category_id)
        REFERENCES transaction_categories (tenant_id, id),
    CONSTRAINT fk_financial_transactions_reversal
        FOREIGN KEY (tenant_id, reversal_of_transaction_id)
        REFERENCES financial_transactions (tenant_id, id),
    CONSTRAINT chk_financial_transactions_type CHECK (
        transaction_type IN (
            'INCOME', 'EXPENSE', 'TRANSFER', 'DEPOSIT', 'WITHDRAWAL',
            'REFUND', 'REVERSAL', 'OPENING_BALANCE', 'BALANCE_ADJUSTMENT'
        )
    ),
    CONSTRAINT chk_financial_transactions_status CHECK (status IN ('DRAFT', 'POSTED')),
    CONSTRAINT chk_financial_transactions_posted_at CHECK (
        (status = 'DRAFT' AND posted_at IS NULL)
        OR (status = 'POSTED' AND posted_at IS NOT NULL)
    ),
    CONSTRAINT chk_financial_transactions_description CHECK (
        CHAR_LENGTH(TRIM(description)) > 0
    )
);

CREATE INDEX ix_financial_transactions_tenant_occurred
    ON financial_transactions (tenant_id, occurred_at, id);

CREATE INDEX ix_financial_transactions_tenant_type_status
    ON financial_transactions (tenant_id, transaction_type, status, occurred_at);

CREATE INDEX ix_financial_transactions_tenant_category
    ON financial_transactions (tenant_id, category_id, occurred_at);

CREATE TABLE ledger_entries
(
    id                BINARY(16)     NOT NULL,
    tenant_id         BINARY(16)     NOT NULL,
    transaction_id    BINARY(16)     NOT NULL,
    ledger_account_id BINARY(16)     NOT NULL,
    line_number       SMALLINT       NOT NULL,
    side              VARCHAR(6)     NOT NULL,
    amount            DECIMAL(24, 8) NOT NULL,
    currency          VARCHAR(12)    NOT NULL,
    created_at        TIMESTAMP(6)   NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    CONSTRAINT pk_ledger_entries PRIMARY KEY (id),
    CONSTRAINT uq_ledger_entries_tenant_id UNIQUE (tenant_id, id),
    CONSTRAINT uq_ledger_entries_transaction_line UNIQUE (tenant_id, transaction_id, line_number),
    CONSTRAINT fk_ledger_entries_transaction
        FOREIGN KEY (tenant_id, transaction_id)
        REFERENCES financial_transactions (tenant_id, id),
    CONSTRAINT fk_ledger_entries_account_currency
        FOREIGN KEY (tenant_id, ledger_account_id, currency)
        REFERENCES ledger_accounts (tenant_id, id, currency),
    CONSTRAINT chk_ledger_entries_line_number CHECK (line_number > 0),
    CONSTRAINT chk_ledger_entries_side CHECK (side IN ('DEBIT', 'CREDIT')),
    CONSTRAINT chk_ledger_entries_amount CHECK (amount > 0)
);

CREATE INDEX ix_ledger_entries_tenant_account
    ON ledger_entries (tenant_id, ledger_account_id, transaction_id);

CREATE TABLE ledger_audit_events
(
    id             BINARY(16)   NOT NULL,
    tenant_id      BINARY(16)   NOT NULL,
    actor_id       BINARY(16)   NULL,
    transaction_id BINARY(16)   NULL,
    action         VARCHAR(40)  NOT NULL,
    event_data     JSON         NOT NULL,
    created_at     TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    CONSTRAINT pk_ledger_audit_events PRIMARY KEY (id),
    CONSTRAINT fk_ledger_audit_events_tenant
        FOREIGN KEY (tenant_id) REFERENCES tenants (id),
    CONSTRAINT fk_ledger_audit_events_actor
        FOREIGN KEY (tenant_id, actor_id)
        REFERENCES tenant_memberships (tenant_id, user_id),
    CONSTRAINT fk_ledger_audit_events_transaction
        FOREIGN KEY (tenant_id, transaction_id)
        REFERENCES financial_transactions (tenant_id, id),
    CONSTRAINT chk_ledger_audit_events_action CHECK (CHAR_LENGTH(TRIM(action)) > 0)
);

CREATE INDEX ix_ledger_audit_events_tenant_transaction
    ON ledger_audit_events (tenant_id, transaction_id, created_at);

INSERT INTO ledger_accounts
    (id, tenant_id, account_class, normal_side, currency, financial_account_id, system_account_code)
SELECT UUID_TO_BIN(UUID(), 0),
       account.tenant_id,
       account.account_class,
       IF(account.account_class = 'ASSET', 'DEBIT', 'CREDIT'),
       account.currency,
       account.id,
       NULL
FROM financial_accounts account;

INSERT INTO ledger_accounts
    (id, tenant_id, account_class, normal_side, currency, financial_account_id, system_account_code)
SELECT UUID_TO_BIN(UUID(), 0),
       account.tenant_id,
       NULL,
       'CREDIT',
       account.currency,
       NULL,
       'OPENING_EQUITY'
FROM financial_accounts account
WHERE account.current_balance <> 0
GROUP BY account.tenant_id, account.currency;

INSERT INTO financial_transactions
    (id, tenant_id, transaction_type, status, description, occurred_at, posted_at, actor_id,
     category_id, external_reference, idempotency_key, request_hash, reversal_of_transaction_id,
     created_at, updated_at)
SELECT UUID_TO_BIN(UUID(), 0),
       account.tenant_id,
       'OPENING_BALANCE',
       'POSTED',
       'Migrated opening balance',
       account.created_at,
       CURRENT_TIMESTAMP(6),
       (
           SELECT membership.user_id
           FROM tenant_memberships membership
           WHERE membership.tenant_id = account.tenant_id
             AND membership.status = 'ACTIVE'
           ORDER BY (membership.role = 'OWNER') DESC, membership.created_at, membership.user_id
           LIMIT 1
       ),
       NULL,
       NULL,
       CONCAT('v5-opening-balance:', HEX(account.id)),
       UNHEX(SHA2(CONCAT('v5-opening-balance:', HEX(account.id)), 256)),
       NULL,
       CURRENT_TIMESTAMP(6),
       CURRENT_TIMESTAMP(6)
FROM financial_accounts account
WHERE account.current_balance <> 0;

INSERT INTO ledger_entries
    (id, tenant_id, transaction_id, ledger_account_id, line_number, side, amount, currency)
SELECT UUID_TO_BIN(UUID(), 0),
       account.tenant_id,
       transaction.id,
       account_ledger.id,
       1,
       CASE
           WHEN account.account_class = 'ASSET' AND account.current_balance > 0 THEN 'DEBIT'
           WHEN account.account_class = 'LIABILITY' AND account.current_balance > 0 THEN 'CREDIT'
           WHEN account.account_class = 'ASSET' AND account.current_balance < 0 THEN 'CREDIT'
           ELSE 'DEBIT'
       END,
       ABS(account.current_balance),
       account.currency
FROM financial_accounts account
JOIN financial_transactions transaction
  ON transaction.tenant_id = account.tenant_id
 AND transaction.idempotency_key = CONCAT('v5-opening-balance:', HEX(account.id))
JOIN ledger_accounts account_ledger
  ON account_ledger.tenant_id = account.tenant_id
 AND account_ledger.financial_account_id = account.id
WHERE account.current_balance <> 0;

INSERT INTO ledger_entries
    (id, tenant_id, transaction_id, ledger_account_id, line_number, side, amount, currency)
SELECT UUID_TO_BIN(UUID(), 0),
       account.tenant_id,
       transaction.id,
       equity_ledger.id,
       2,
       CASE
           WHEN account.account_class = 'ASSET' AND account.current_balance > 0 THEN 'CREDIT'
           WHEN account.account_class = 'LIABILITY' AND account.current_balance > 0 THEN 'DEBIT'
           WHEN account.account_class = 'ASSET' AND account.current_balance < 0 THEN 'DEBIT'
           ELSE 'CREDIT'
       END,
       ABS(account.current_balance),
       account.currency
FROM financial_accounts account
JOIN financial_transactions transaction
  ON transaction.tenant_id = account.tenant_id
 AND transaction.idempotency_key = CONCAT('v5-opening-balance:', HEX(account.id))
JOIN ledger_accounts equity_ledger
  ON equity_ledger.tenant_id = account.tenant_id
 AND equity_ledger.currency = account.currency
 AND equity_ledger.system_account_code = 'OPENING_EQUITY'
WHERE account.current_balance <> 0;

INSERT INTO ledger_audit_events
    (id, tenant_id, actor_id, transaction_id, action, event_data)
SELECT UUID_TO_BIN(UUID(), 0),
       account.tenant_id,
       transaction.actor_id,
       transaction.id,
       'OPENING_BALANCE_MIGRATED',
       JSON_OBJECT(
           'source', 'financial_accounts.current_balance',
           'accountId', BIN_TO_UUID(account.id, 0),
           'balance', CAST(account.current_balance AS CHAR),
           'currency', account.currency,
           'accountClass', account.account_class
       )
FROM financial_accounts account
JOIN financial_transactions transaction
  ON transaction.tenant_id = account.tenant_id
 AND transaction.idempotency_key = CONCAT('v5-opening-balance:', HEX(account.id))
WHERE account.current_balance <> 0;

INSERT INTO ledger_audit_events
    (id, tenant_id, actor_id, transaction_id, action, event_data)
SELECT UUID_TO_BIN(UUID(), 0),
       account.tenant_id,
       (
           SELECT membership.user_id
           FROM tenant_memberships membership
           WHERE membership.tenant_id = account.tenant_id
             AND membership.status = 'ACTIVE'
           ORDER BY (membership.role = 'OWNER') DESC, membership.created_at, membership.user_id
           LIMIT 1
       ),
       NULL,
       'LEDGER_ACCOUNT_MIGRATED',
       JSON_OBJECT(
           'financialAccountId', BIN_TO_UUID(account.id, 0),
           'accountClass', account.account_class,
           'currency', account.currency
       )
FROM financial_accounts account;

DELIMITER //

CREATE TRIGGER trg_ledger_accounts_validate_financial_link
BEFORE INSERT ON ledger_accounts
FOR EACH ROW
BEGIN
    IF NEW.financial_account_id IS NOT NULL
        AND NOT EXISTS (
            SELECT 1
            FROM financial_accounts financial
            WHERE financial.tenant_id = NEW.tenant_id
              AND financial.id = NEW.financial_account_id
              AND financial.account_class = NEW.account_class
              AND financial.currency = NEW.currency
              AND NEW.normal_side = IF(financial.account_class = 'ASSET', 'DEBIT', 'CREDIT')
        ) THEN
        SIGNAL SQLSTATE '45000'
            SET MESSAGE_TEXT = 'Ledger account must match its financial account';
    END IF;
END//

CREATE TRIGGER trg_financial_transactions_insert_draft_only
BEFORE INSERT ON financial_transactions
FOR EACH ROW
BEGIN
    IF NEW.status <> 'DRAFT' THEN
        SIGNAL SQLSTATE '45000'
            SET MESSAGE_TEXT = 'Transactions must be inserted as drafts before posting';
    END IF;
END//

CREATE TRIGGER trg_ledger_accounts_freeze_posted
BEFORE UPDATE ON ledger_accounts
FOR EACH ROW
BEGIN
    IF OLD.id <> NEW.id
        OR OLD.tenant_id <> NEW.tenant_id
        OR NOT (OLD.financial_account_id <=> NEW.financial_account_id)
        OR NOT (OLD.system_account_code <=> NEW.system_account_code) THEN
        SIGNAL SQLSTATE '45000'
            SET MESSAGE_TEXT = 'Ledger account identity is immutable';
    END IF;

    IF NEW.financial_account_id IS NOT NULL
        AND NOT EXISTS (
            SELECT 1
            FROM financial_accounts financial
            WHERE financial.tenant_id = NEW.tenant_id
              AND financial.id = NEW.financial_account_id
              AND financial.account_class = NEW.account_class
              AND financial.currency = NEW.currency
              AND NEW.normal_side = IF(financial.account_class = 'ASSET', 'DEBIT', 'CREDIT')
        ) THEN
        SIGNAL SQLSTATE '45000'
            SET MESSAGE_TEXT = 'Ledger account must match its financial account';
    END IF;

    IF (
        NOT (OLD.account_class <=> NEW.account_class)
        OR OLD.normal_side <> NEW.normal_side
        OR OLD.currency <> NEW.currency
    ) AND EXISTS (
        SELECT 1
        FROM ledger_entries entry
        JOIN financial_transactions transaction_record
          ON transaction_record.tenant_id = entry.tenant_id
         AND transaction_record.id = entry.transaction_id
        WHERE entry.tenant_id = OLD.tenant_id
          AND entry.ledger_account_id = OLD.id
          AND transaction_record.status = 'POSTED'
    ) THEN
        SIGNAL SQLSTATE '45000'
            SET MESSAGE_TEXT = 'Ledger account class and currency are immutable after posting';
    END IF;
END//

CREATE TRIGGER trg_ledger_accounts_preserve_financial_link
BEFORE DELETE ON ledger_accounts
FOR EACH ROW
BEGIN
    IF OLD.financial_account_id IS NOT NULL THEN
        SIGNAL SQLSTATE '45000'
            SET MESSAGE_TEXT = 'Financial accounts must retain their ledger account';
    END IF;
END//

CREATE TRIGGER trg_financial_accounts_create_ledger
AFTER INSERT ON financial_accounts
FOR EACH ROW
BEGIN
    INSERT INTO ledger_accounts
        (id, tenant_id, account_class, normal_side, currency, financial_account_id, system_account_code)
    VALUES (
        UUID_TO_BIN(UUID(), 0),
        NEW.tenant_id,
        NEW.account_class,
        IF(NEW.account_class = 'ASSET', 'DEBIT', 'CREDIT'),
        NEW.currency,
        NEW.id,
        NULL
    );
END//

CREATE TRIGGER trg_financial_accounts_update_ledger
AFTER UPDATE ON financial_accounts
FOR EACH ROW
BEGIN
    UPDATE ledger_accounts
    SET account_class = NEW.account_class,
        normal_side = IF(NEW.account_class = 'ASSET', 'DEBIT', 'CREDIT'),
        currency = NEW.currency
    WHERE tenant_id = NEW.tenant_id
      AND financial_account_id = NEW.id;
END//

CREATE TRIGGER trg_ledger_entries_insert_draft_only
BEFORE INSERT ON ledger_entries
FOR EACH ROW
BEGIN
    DECLARE parent_status VARCHAR(12);
    SELECT status INTO parent_status
    FROM financial_transactions
    WHERE tenant_id = NEW.tenant_id AND id = NEW.transaction_id;
    IF parent_status = 'POSTED' THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Posted ledger entries are immutable';
    END IF;
END//

CREATE TRIGGER trg_ledger_entries_update_draft_only
BEFORE UPDATE ON ledger_entries
FOR EACH ROW
BEGIN
    DECLARE parent_status VARCHAR(12);
    SELECT status INTO parent_status
    FROM financial_transactions
    WHERE tenant_id = OLD.tenant_id AND id = OLD.transaction_id;
    IF parent_status = 'POSTED' THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Posted ledger entries are immutable';
    END IF;
END//

CREATE TRIGGER trg_ledger_entries_delete_draft_only
BEFORE DELETE ON ledger_entries
FOR EACH ROW
BEGIN
    DECLARE parent_status VARCHAR(12);
    SELECT status INTO parent_status
    FROM financial_transactions
    WHERE tenant_id = OLD.tenant_id AND id = OLD.transaction_id;
    IF parent_status = 'POSTED' THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Posted ledger entries are immutable';
    END IF;
END//

CREATE TRIGGER trg_financial_transactions_update_draft_only
BEFORE UPDATE ON financial_transactions
FOR EACH ROW
BEGIN
    DECLARE entry_count INT;
    DECLARE currency_count INT;
    DECLARE debit_total DECIMAL(65, 8);
    DECLARE credit_total DECIMAL(65, 8);

    IF OLD.status = 'POSTED' THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Posted transactions are immutable';
    END IF;

    IF OLD.status = 'DRAFT' AND NEW.status = 'POSTED' THEN
        SELECT COUNT(*),
               COUNT(DISTINCT currency),
               COALESCE(SUM(CASE WHEN side = 'DEBIT' THEN amount ELSE 0 END), 0),
               COALESCE(SUM(CASE WHEN side = 'CREDIT' THEN amount ELSE 0 END), 0)
        INTO entry_count, currency_count, debit_total, credit_total
        FROM ledger_entries
        WHERE tenant_id = NEW.tenant_id AND transaction_id = NEW.id;

        IF entry_count < 2 OR currency_count <> 1 OR debit_total <> credit_total THEN
            SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Posted journal must balance in one currency';
        END IF;

        SET NEW.posted_at = CURRENT_TIMESTAMP(6);
    END IF;
END//

CREATE TRIGGER trg_financial_transactions_delete_posted
BEFORE DELETE ON financial_transactions
FOR EACH ROW
BEGIN
    IF OLD.status = 'POSTED' THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Posted transactions are immutable';
    END IF;
END//

CREATE TRIGGER trg_ledger_audit_events_no_update
BEFORE UPDATE ON ledger_audit_events
FOR EACH ROW
BEGIN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Ledger audit events are append-only';
END//

CREATE TRIGGER trg_ledger_audit_events_no_delete
BEFORE DELETE ON ledger_audit_events
FOR EACH ROW
BEGIN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Ledger audit events are append-only';
END//

DELIMITER ;

CREATE SQL SECURITY INVOKER VIEW v_ledger_balance_reconciliation AS
SELECT account.tenant_id,
       account.id AS financial_account_id,
       account.current_balance AS projected_balance,
       COALESCE(
           SUM(
               CASE
                   WHEN transaction_record.id IS NOT NULL
                    AND entry.side = ledger.normal_side THEN entry.amount
                   WHEN transaction_record.id IS NOT NULL THEN -entry.amount
                   ELSE 0
               END
           ),
           0
       ) AS ledger_balance,
       account.current_balance - COALESCE(
           SUM(
               CASE
                   WHEN transaction_record.id IS NOT NULL
                    AND entry.side = ledger.normal_side THEN entry.amount
                   WHEN transaction_record.id IS NOT NULL THEN -entry.amount
                   ELSE 0
               END
           ),
           0
       ) AS difference
FROM financial_accounts account
JOIN ledger_accounts ledger
  ON ledger.tenant_id = account.tenant_id
 AND ledger.financial_account_id = account.id
LEFT JOIN ledger_entries entry
  ON entry.tenant_id = ledger.tenant_id
 AND entry.ledger_account_id = ledger.id
LEFT JOIN financial_transactions transaction_record
  ON transaction_record.tenant_id = entry.tenant_id
 AND transaction_record.id = entry.transaction_id
 AND transaction_record.status = 'POSTED'
GROUP BY account.tenant_id, account.id, account.current_balance, ledger.normal_side;
