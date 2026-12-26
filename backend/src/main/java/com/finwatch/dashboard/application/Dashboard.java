package com.finwatch.dashboard.application;

import com.finwatch.account.domain.FinancialAccount;
import com.finwatch.savings.application.SavingsGoalView;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * One tenant's figures for a period. Balances and savings are as of the end of the period; income,
 * expenses and spending happened during it. Account and goal counts are current.
 *
 * @param to null when the period runs up to now
 */
public record Dashboard(
        LocalDate from,
        LocalDate to,
        int totalAccounts,
        int activeAccounts,
        int excludedAccounts,
        int activeGoals,
        List<CurrencySummary> currencies,
        List<SavingsGoalView> openGoals) {

    /**
     * Every currency has its own figures because there is no exchange rate to combine them with.
     *
     * @param candles empty for a period that has ended, and for a currency without tracked accounts
     */
    public record CurrencySummary(
            String currency,
            BigDecimal balance,
            BigDecimal income,
            BigDecimal expenses,
            BigDecimal saved,
            FlowSeries series,
            List<BalanceSeries.Candle> candles,
            List<Spending> spending,
            List<AccountBalance> accounts) {
        public BigDecimal netCashFlow() {
            return income.subtract(expenses);
        }
    }

    public record Spending(UUID categoryId, String categoryName, BigDecimal amount, BigDecimal percent) {
    }

    /** {@code balance} is negative for money owed. {@code percent} is null unless it is positive. */
    public record AccountBalance(FinancialAccount account, BigDecimal balance, BigDecimal percent) {
    }
}
