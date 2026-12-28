package com.finwatch.analytics.application;

import com.finwatch.analytics.domain.DateSpan;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Totals of posted ledger entries for one tenant's tracked accounts. It never writes. */
public interface AnalyticsRepository {
    /** Income and expenses per account and category, without transactions that were later reversed. */
    List<Flow> flows(UUID tenantId, DateSpan span);

    /** Everything that changed an account's balance. Added to the opening balance it gives the closing one. */
    List<Movement> movements(UUID tenantId, DateSpan span);

    /** Money into and out of each savings goal, in date order. */
    List<SavingsDay> savingsByDay(UUID tenantId, DateSpan span);

    /** The day of the oldest record in each currency. */
    Map<String, LocalDate> firstRecords(UUID tenantId);

    /** The category is null for transactions without one. */
    record Flow(UUID accountId, String currency, boolean income, UUID categoryId, String categoryName,
                BigDecimal amount) {
    }

    /** Positive amounts raise the account's balance. */
    record Movement(UUID accountId, Kind kind, BigDecimal amount) {
    }

    record SavingsDay(UUID goalId, String currency, LocalDate day, BigDecimal contributed, BigDecimal withdrawn) {
    }

    enum Kind {
        INCOME,
        EXPENSE,
        TRANSFER_IN,
        TRANSFER_OUT,
        /** Money an account started with. */
        OPENING,
        /** Corrections of a balance. */
        CORRECTION,
        FROM_SAVINGS,
        TO_SAVINGS,
        /** Reversed transactions and the reversals themselves. They cancel out once both are in the period. */
        REVERSED
    }
}
