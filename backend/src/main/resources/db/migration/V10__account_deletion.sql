-- People can delete their FINWATCH account, which erases their ledger too. The ledger stays
-- append-only for everything else: these guards step aside only for the one tenant that the
-- current database session has named in @finwatch_erasing_tenant.
DELIMITER //

DROP TRIGGER trg_ledger_accounts_preserve_financial_link//

CREATE TRIGGER trg_ledger_accounts_preserve_financial_link
BEFORE DELETE ON ledger_accounts
FOR EACH ROW
BEGIN
    IF OLD.financial_account_id IS NOT NULL AND NOT (OLD.tenant_id <=> @finwatch_erasing_tenant) THEN
        SIGNAL SQLSTATE '45000'
            SET MESSAGE_TEXT = 'Financial accounts must retain their ledger account';
    END IF;
END//

DROP TRIGGER trg_ledger_entries_delete_draft_only//

CREATE TRIGGER trg_ledger_entries_delete_draft_only
BEFORE DELETE ON ledger_entries
FOR EACH ROW
BEGIN
    DECLARE parent_status VARCHAR(12);
    SELECT status INTO parent_status
    FROM financial_transactions
    WHERE tenant_id = OLD.tenant_id AND id = OLD.transaction_id;
    IF parent_status = 'POSTED' AND NOT (OLD.tenant_id <=> @finwatch_erasing_tenant) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Posted ledger entries are immutable';
    END IF;
END//

DROP TRIGGER trg_financial_transactions_delete_posted//

CREATE TRIGGER trg_financial_transactions_delete_posted
BEFORE DELETE ON financial_transactions
FOR EACH ROW
BEGIN
    IF OLD.status = 'POSTED' AND NOT (OLD.tenant_id <=> @finwatch_erasing_tenant) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Posted transactions are immutable';
    END IF;
END//

DROP TRIGGER trg_ledger_audit_events_no_delete//

CREATE TRIGGER trg_ledger_audit_events_no_delete
BEFORE DELETE ON ledger_audit_events
FOR EACH ROW
BEGIN
    IF NOT (OLD.tenant_id <=> @finwatch_erasing_tenant) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Ledger audit events are append-only';
    END IF;
END//

DELIMITER ;

-- Deliberately anonymous: nothing here says who answered.
CREATE TABLE account_deletion_surveys
(
    id         BINARY(16)   NOT NULL,
    reason     VARCHAR(32)  NOT NULL,
    comment    VARCHAR(500) NULL,
    created_on DATE         NOT NULL,
    CONSTRAINT pk_account_deletion_surveys PRIMARY KEY (id),
    CONSTRAINT chk_account_deletion_reason CHECK (reason IN (
        'NOT_USEFUL', 'MISSING_FEATURES', 'HARD_TO_USE', 'PRIVACY', 'USING_ANOTHER_APP', 'OTHER'))
);
