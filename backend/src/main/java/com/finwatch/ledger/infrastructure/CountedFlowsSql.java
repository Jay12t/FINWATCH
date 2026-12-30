package com.finwatch.ledger.infrastructure;

/**
 * The one definition of what counts as income or an expense: a posted transaction that was not reversed, on an
 * account its owner tracks. Removed accounts still count, because removing one does not undo what happened on it.
 */
public final class CountedFlowsSql {
    /** Needs the financial account under the name {@code account}. */
    public static final String TRACKED_ACCOUNT = "account.include_in_tracking = TRUE";

    /** Add further joins, then {@link #WHERE_COUNTED}, then the wanted types. */
    public static final String FROM_FLOWS =
            " FROM financial_transactions transaction_record "
                    + "JOIN ledger_entries entry ON entry.tenant_id = transaction_record.tenant_id "
                    + "AND entry.transaction_id = transaction_record.id "
                    + "JOIN ledger_accounts ledger ON ledger.tenant_id = entry.tenant_id "
                    + "AND ledger.id = entry.ledger_account_id "
                    + "JOIN financial_accounts account ON account.tenant_id = ledger.tenant_id "
                    + "AND account.id = ledger.financial_account_id AND " + TRACKED_ACCOUNT + " "
                    + "LEFT JOIN financial_transactions reversal "
                    + "ON reversal.tenant_id = transaction_record.tenant_id "
                    + "AND reversal.reversal_of_transaction_id = transaction_record.id "
                    + "AND reversal.status = 'POSTED' ";

    /** Parameters: the tenant, then the first day. */
    public static final String WHERE_COUNTED =
            "WHERE transaction_record.tenant_id = ? AND transaction_record.status = 'POSTED' "
                    + "AND reversal.id IS NULL AND transaction_record.occurred_at >= ? ";

    /** The keys of the entries that cancel a removed statement. */
    static final String REMOVAL_KEYS = "import-removal:%";

    /**
     * Leaves out the records of a removed statement and the entries that cancel them, as if it was never imported.
     *
     * @param record the name of the transactions table in the query
     */
    public static String notRemoved(String record) {
        return "(" + record + ".idempotency_key NOT LIKE '" + REMOVAL_KEYS + "' AND NOT EXISTS ("
                + "SELECT 1 FROM financial_transactions removal WHERE removal.tenant_id = " + record + ".tenant_id "
                + "AND removal.reversal_of_transaction_id = " + record + ".id "
                + "AND removal.idempotency_key LIKE '" + REMOVAL_KEYS + "'))";
    }

    private CountedFlowsSql() {
    }
}
