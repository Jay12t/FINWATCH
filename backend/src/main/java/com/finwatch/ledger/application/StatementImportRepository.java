package com.finwatch.ledger.application;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Finds what each imported statement recorded. */
public interface StatementImportRepository {
    /** Newest first. Leaves out imports with nothing left to remove, and those a connected institution relies on. */
    List<StatementImport> findRemovable(UUID tenantId);

    Optional<UUID> findAccountId(UUID tenantId, UUID importId);

    /** What this import recorded that still counts, with the correction made to keep the balance. */
    List<ImportedRecord> findRecords(UUID tenantId, UUID importId);

    /** Says if this transaction was removed together with its whole statement. */
    boolean isRemoved(UUID tenantId, UUID transactionId);

    /**
     * @param accountRemoved the person took this account out of their list, but its history still counts
     * @param count          transactions that still count, which {@code from} and {@code to} describe too
     */
    record StatementImport(
            UUID id,
            UUID accountId,
            String accountName,
            boolean accountRemoved,
            String currency,
            LocalDate importedOn,
            int count,
            LocalDate from,
            LocalDate to,
            BigDecimal balance,
            BigDecimal balanceAfterRemoval) {
    }

    /**
     * @param line    false for the balance correction
     * @param claimed a connected institution reported the same transaction
     */
    record ImportedRecord(UUID transactionId, boolean line, boolean claimed) {
    }
}
