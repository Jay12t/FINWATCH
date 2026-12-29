package com.finwatch.dashboard.application;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Totals of posted ledger entries for one tenant. Flows cover tracked accounts, also when they were removed
 * since, and leave out transactions that were later reversed. Balances leave removed accounts out. {@code to} is inclusive; null means up to now.
 */
public interface DashboardRepository {
    /** Debits less credits per financial account, so money owed is negative. */
    Map<UUID, BigDecimal> accountBalances(UUID tenantId, LocalDate to);

    List<DailyFlow> dailyFlows(UUID tenantId, LocalDate from, LocalDate to);

    /** Largest first. */
    List<CategorySpending> spendingByCategory(UUID tenantId, LocalDate from, LocalDate to);

    /**
     * What each event did to the total of tracked accounts, oldest first. A transfer between two of them
     * cancels out. An opening balance, with its later corrections, counts from the account's first record,
     * because it is what the person held before anything else happened.
     */
    List<BalanceChange> balanceChanges(UUID tenantId, LocalDate from);

    /** @param opening whether this is money an account started with */
    record BalanceChange(String currency, LocalDate day, BigDecimal amount, boolean opening) {
    }

    record DailyFlow(String currency, LocalDate day, BigDecimal income, BigDecimal expenses) {
    }

    /** {@code categoryId} and {@code categoryName} are null for expenses without a category. */
    record CategorySpending(String currency, UUID categoryId, String categoryName, BigDecimal amount) {
    }
}
