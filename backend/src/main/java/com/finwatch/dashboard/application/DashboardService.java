package com.finwatch.dashboard.application;

import com.finwatch.account.application.FinancialAccountService;
import com.finwatch.account.domain.AccountStatus;
import com.finwatch.account.domain.FinancialAccount;
import com.finwatch.dashboard.application.Dashboard.AccountBalance;
import com.finwatch.dashboard.application.Dashboard.CurrencySummary;
import com.finwatch.dashboard.application.Dashboard.Spending;
import com.finwatch.dashboard.application.DashboardRepository.BalanceChange;
import com.finwatch.dashboard.application.DashboardRepository.CategorySpending;
import com.finwatch.dashboard.application.DashboardRepository.DailyFlow;
import com.finwatch.ledger.application.TransactionException;
import com.finwatch.savings.application.SavingsGoalService;
import com.finwatch.savings.application.SavingsGoalView;
import com.finwatch.savings.domain.SavingsGoalStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Function;

/** Combines ledger totals with the existing account and savings modules. It never writes anything. */
@Service
public class DashboardService {
    private static final int MAX_YEARS = 5;
    private static final BigDecimal ONE_HUNDRED = BigDecimal.valueOf(100);

    private final DashboardRepository dashboard;
    private final FinancialAccountService accounts;
    private final SavingsGoalService savings;

    public DashboardService(
            DashboardRepository dashboard, FinancialAccountService accounts, SavingsGoalService savings) {
        this.dashboard = dashboard;
        this.accounts = accounts;
        this.savings = savings;
    }

    /** All reads share one database snapshot, so the figures always agree with each other. */
    @Transactional(readOnly = true)
    public Dashboard get(UUID tenantId, LocalDate from, LocalDate to) {
        LocalDate end = requireRange(from, to);

        List<FinancialAccount> all = accounts.list(tenantId, false);
        List<FinancialAccount> tracked = all.stream().filter(FinancialAccount::includeInTracking).toList();
        List<FinancialAccount> existing = tracked.stream()
                .filter(account -> to == null || !account.createdAt().toLocalDate().isAfter(to))
                .toList();
        Map<UUID, BigDecimal> balances = dashboard.accountBalances(tenantId, to);
        List<DailyFlow> flows = dashboard.dailyFlows(tenantId, from, to);
        List<CategorySpending> spending = dashboard.spendingByCategory(tenantId, from, to);
        List<BalanceChange> changes = to == null ? dashboard.balanceChanges(tenantId, from) : List.of();
        List<SavingsGoalView> goals = savings.listAsOf(tenantId, to);

        TreeSet<String> currencies = new TreeSet<>();
        tracked.forEach(account -> currencies.add(account.currency()));
        flows.forEach(flow -> currencies.add(flow.currency()));
        goals.stream()
                .filter(goal -> goal.goal().status() != SavingsGoalStatus.CANCELLED
                        || goal.progress().saved().signum() != 0)
                .forEach(goal -> currencies.add(goal.goal().currency()));
        List<CurrencySummary> summaries = currencies.stream()
                .sorted(Comparator.comparingLong((String currency) -> tracked.stream()
                        .filter(account -> account.currency().equals(currency)).count()).reversed())
                .map(currency -> summary(
                        currency, from, end,
                        existing.stream().filter(account -> account.currency().equals(currency)).toList(),
                        balances,
                        flows.stream().filter(flow -> flow.currency().equals(currency)).toList(),
                        to != null ? null
                                : changes.stream().filter(change -> change.currency().equals(currency)).toList(),
                        spending.stream().filter(item -> item.currency().equals(currency)).toList(),
                        goals.stream().filter(goal -> goal.goal().currency().equals(currency)).toList()))
                .toList();

        return new Dashboard(
                from,
                to,
                all.size(),
                (int) tracked.stream().filter(account -> account.status() == AccountStatus.ACTIVE).count(),
                all.size() - tracked.size(),
                (int) (to == null ? goals : savings.list(tenantId)).stream()
                        .filter(goal -> goal.goal().status() == SavingsGoalStatus.ACTIVE).count(),
                summaries,
                goals.stream()
                        .filter(goal -> goal.goal().status() == SavingsGoalStatus.ACTIVE
                                || goal.goal().status() == SavingsGoalStatus.PAUSED)
                        .toList());
    }

    private static CurrencySummary summary(
            String currency,
            LocalDate from,
            LocalDate end,
            List<FinancialAccount> accounts,
            Map<UUID, BigDecimal> balances,
            List<DailyFlow> flows,
            List<BalanceChange> changes,
            List<CategorySpending> spending,
            List<SavingsGoalView> goals) {
        Function<FinancialAccount, BigDecimal> balance =
                account -> balances.getOrDefault(account.id(), BigDecimal.ZERO);
        BigDecimal held = sum(accounts, account -> balance.apply(account).max(BigDecimal.ZERO));
        BigDecimal expenses = sum(flows, DailyFlow::expenses);
        // The last recorded day can be one ahead of UTC for users in later time zones.
        LocalDate lastDay = flows.isEmpty() ? end : flows.get(flows.size() - 1).day();
        if (changes != null && !changes.isEmpty() && changes.get(changes.size() - 1).day().isAfter(lastDay)) {
            lastDay = changes.get(changes.size() - 1).day();
        }
        BigDecimal total = sum(accounts, balance);
        FlowSeries series = FlowSeries.of(from, lastDay.isAfter(end) ? lastDay : end, flows);
        return new CurrencySummary(
                currency,
                total,
                sum(flows, DailyFlow::income),
                expenses,
                sum(goals, goal -> goal.progress().saved()),
                series,
                changes == null || accounts.isEmpty() ? List.of() : candles(total, series, changes),
                spending.stream()
                        .map(item -> new Spending(item.categoryId(), item.categoryName(), item.amount(),
                                percent(item.amount(), expenses)))
                        .toList(),
                accounts.stream()
                        .map(account -> new AccountBalance(account, balance.apply(account),
                                balance.apply(account).signum() > 0 ? percent(balance.apply(account), held) : null))
                        .sorted(Comparator.comparing(AccountBalance::balance).reversed())
                        .toList());
    }

    private static List<BalanceSeries.Candle> candles(
            BigDecimal total, FlowSeries series, List<BalanceChange> changes) {
        // Nothing was held before the period when it starts from zero with an account's first money.
        boolean fromNothing = !changes.isEmpty() && changes.get(0).opening()
                && total.compareTo(sum(changes, BalanceChange::amount)) == 0;
        return BalanceSeries.of(total, series.points(), changes, fromNothing);
    }

    /** Returns the last day to chart. */
    private static LocalDate requireRange(LocalDate from, LocalDate to) {
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        // One day of tolerance covers users whose local date is ahead of UTC.
        LocalDate latest = today.plusDays(1);
        if (from.isAfter(latest) || (to != null && to.isAfter(latest))) {
            throw TransactionException.invalid("Choose dates that are not in the future.");
        }
        if (to != null && from.isAfter(to)) {
            throw TransactionException.invalid("The start date must not be after the end date.");
        }
        LocalDate end = to != null ? to : from.isAfter(today) ? from : today;
        if (from.isBefore(end.minusYears(MAX_YEARS))) {
            throw TransactionException.invalid("Choose a period of up to " + MAX_YEARS + " years.");
        }
        return end;
    }

    private static <T> BigDecimal sum(List<T> items, Function<T, BigDecimal> amount) {
        return items.stream().map(amount).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static BigDecimal percent(BigDecimal part, BigDecimal whole) {
        return part.multiply(ONE_HUNDRED).divide(whole, 1, RoundingMode.HALF_UP);
    }
}
