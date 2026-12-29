package com.finwatch.analytics.application;

import com.finwatch.account.domain.FinancialAccount;
import com.finwatch.analytics.application.AnalyticsRepository.Kind;
import com.finwatch.analytics.domain.Compared;
import com.finwatch.analytics.domain.DateSpan;
import com.finwatch.analytics.domain.ReportPeriod;
import com.finwatch.dashboard.application.FlowSeries;
import com.finwatch.savings.domain.SavingsGoal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Recorded facts for one period. Currencies are never combined.
 *
 * @param comparedWith null when no comparison was asked for
 */
public record Report(
        ReportPeriod period, DateSpan comparedWith, FlowSeries.Step step, List<CurrencyReport> currencies) {

    /** @param compared whether there were records in this currency by the end of the earlier period */
    public record CurrencyReport(
            String currency,
            boolean compared,
            Side income,
            Side expenses,
            Compared netCashFlow,
            BigDecimal keptPercent,
            List<Point> series,
            Balances balances,
            Savings savings) {
    }

    /** Income or expenses. */
    public record Side(Compared total, List<Line> categories, List<Line> accounts) {
    }

    /**
     * One category or account.
     *
     * @param id null for transactions without a category
     * @param percent share of this period's total, or null when the total is zero
     */
    public record Line(UUID id, String name, boolean removed, Compared amount, BigDecimal percent) {
    }

    /** @param saved the total in savings goals when the step ended */
    public record Point(
            LocalDate from,
            LocalDate to,
            BigDecimal income,
            BigDecimal expenses,
            BigDecimal contributed,
            BigDecimal withdrawn,
            BigDecimal saved) {
    }

    /** The totals leave removed accounts out. */
    public record Balances(BigDecimal opening, BigDecimal closing, List<AccountActivity> accounts) {
    }

    /**
     * The opening balance and all movements add up to the closing balance. Money owed is negative.
     *
     * @param percent share of all money held, or null when nothing is held or the account was removed
     */
    public record AccountActivity(
            FinancialAccount account,
            boolean removed,
            BigDecimal opening,
            Map<Kind, BigDecimal> movements,
            BigDecimal closing,
            BigDecimal percent) {
    }

    public record Savings(
            BigDecimal opening,
            Compared contributed,
            Compared withdrawn,
            BigDecimal closing,
            List<GoalActivity> goals) {
    }

    public record GoalActivity(
            SavingsGoal goal,
            BigDecimal opening,
            BigDecimal contributed,
            BigDecimal withdrawn,
            BigDecimal closing,
            BigDecimal percentComplete) {
    }
}
