-- Only the last four digits are ever kept, so a full account number cannot leak from here.
ALTER TABLE financial_accounts
    ADD COLUMN account_number_last4 CHAR(4) NULL,
    ADD CONSTRAINT chk_financial_accounts_last4
        CHECK (account_number_last4 IS NULL OR REGEXP_LIKE(account_number_last4, '^[0-9]{4}$'));
