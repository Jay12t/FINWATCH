package com.finwatch.ledger.application;

import com.finwatch.ledger.domain.FinancialTransaction;
import com.finwatch.ledger.domain.LedgerAccount;
import com.finwatch.ledger.domain.LedgerJournal;
import com.finwatch.ledger.domain.SystemAccountCode;
import com.finwatch.ledger.domain.TransactionType;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

public interface TransactionRepository {
    Optional<StoredRequest> findByIdempotencyKey(UUID tenantId, String idempotencyKey);

    LedgerAccount financialLedgerAccount(UUID tenantId, UUID financialAccountId);

    /** Returns the tenant's system account for this currency, creating it on first use. */
    LedgerAccount systemLedgerAccount(UUID tenantId, String currency, SystemAccountCode code);

    LedgerAccount savingsGoalLedgerAccount(UUID tenantId, UUID savingsGoalId);

    LedgerJournal findJournal(UUID tenantId, UUID transactionId);

    /** Writes the draft and its entries, posts it, and records an audit event. */
    void post(
            FinancialTransaction draft,
            LedgerJournal journal,
            UUID financialAccountId,
            String idempotencyKey,
            byte[] requestHash);

    /** Appends an audit event that is not tied to a transaction. */
    void audit(UUID tenantId, UUID actorId, String action, Map<String, String> details);

    Optional<TransactionView> findView(UUID tenantId, UUID transactionId);

    /** Newest first. */
    List<TransactionView> findHistory(UUID tenantId, HistoryFilter filter, int limit, long offset);

    long countHistory(UUID tenantId, HistoryFilter filter);

    /**
     * Null values do not filter. Dates are inclusive.
     *
     * @param trackedOnly leaves out accounts that are excluded from tracking
     */
    record HistoryFilter(
            UUID accountId, TransactionType type, LocalDate from, LocalDate to, boolean trackedOnly) {
    }

    record StoredRequest(UUID transactionId, byte[] requestHash) {
    }
}
