package com.finwatch.analytics.application;

import com.finwatch.account.application.FinancialAccountService;
import com.finwatch.account.domain.AccountStatus;
import com.finwatch.account.domain.FinancialAccount;
import com.finwatch.analytics.application.AnalyticsRepository.Flow;
import com.finwatch.analytics.application.AnalyticsRepository.Kind;
import com.finwatch.analytics.application.AnalyticsRepository.Movement;
import com.finwatch.analytics.application.AnalyticsRepository.SavingsDay;
import com.finwatch.analytics.application.Report.AccountActivity;
import com.finwatch.analytics.application.Report.Balances;
import com.finwatch.analytics.application.Report.CurrencyReport;
import com.finwatch.analytics.application.Report.GoalActivity;
import com.finwatch.analytics.application.Report.Line;
import com.finwatch.analytics.application.Report.Point;
import com.finwatch.analytics.application.Report.Savings;
import com.finwatch.analytics.application.Report.Side;
import com.finwatch.analytics.domain.Compared;
import com.finwatch.analytics.domain.DateSpan;
import com.finwatch.analytics.domain.ReportPeriod;
import com.finwatch.analytics.domain.ReportPeriod.Comparison;
import com.finwatch.analytics.domain.ReportPeriod.Type;
import com.finwatch.dashboard.application.DashboardRepository;
import com.finwatch.dashboard.application.DashboardRepository.DailyFlow;
import com.finwatch.dashboard.application.FlowSeries;
import com.finwatch.dashboard.application.FlowSeries.Step;
import com.finwatch.ledger.application.TransactionException;
import com.finwatch.savings.application.SavingsGoalService;
import com.finwatch.savings.application.SavingsGoalView;
import com.finwatch.savings.domain.SavingsGoalStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Function;

/** Adds up recorded facts. Balances come from the dashboard's ledger query, and nothing is ever written. */
@Service
public class ReportService {
    private static final LocalDate EARLIEST = LocalDate.of(1970, 1, 1);
    private static final int MAX_YEARS = 5;
    private static final int MAX_POINTS = 400;

    private final AnalyticsRepository analytics;
    private final DashboardRepository ledger;
    private final FinancialAccountService accounts;
    private final SavingsGoalService savings;

    public ReportService(
            AnalyticsRepository analytics,
            DashboardRepository ledger,
            FinancialAccountService accounts,
            SavingsGoalService savings) {
        this.analytics = analytics;
        this.ledger = ledger;
        this.accounts = accounts;
        this.savings = savings;
    }

    /**
     * @param date any day in the wanted calendar period, or null for the current one
     * @param from first day of a chosen range, only for {@link Type#CUSTOM}
     * @param to last day of a chosen range, only for {@link Type#CUSTOM}
     * @param step null for the size that suits the period
     */
    public record Request(
            Type period, LocalDate date, LocalDate from, LocalDate to, Step step, Comparison comparison) {
    }

    /** All reads share one database snapshot, so the figures always agree with each other. */
    @Transactional(readOnly = true)
    public Report get(UUID tenantId, Request request) {
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        ReportPeriod period = period(request, today);
        Step step = step(request.step(), period);
        DateSpan before = period.comparison(request.comparison());
        // Records can be dated one day ahead of the server, and must not be missed in the current period.
        LocalDate latest = today.plusDays(1);
        DateSpan span = new DateSpan(period.from(), period.to().isAfter(latest) ? latest : period.to());
        LocalDate dayBefore = span.from().minusDays(1);

        Snapshot data = new Snapshot(
                period,
                span,
                before,
                step,
                accounts.list(tenantId, true).stream().filter(FinancialAccount::includeInTracking).toList(),
                ledger.accountBalances(tenantId, dayBefore),
                ledger.accountBalances(tenantId, span.to()),
                ledger.dailyFlows(tenantId, span.from(), span.to()),
                analytics.flows(tenantId, span),
                before == null ? List.of() : analytics.flows(tenantId, before),
                analytics.movements(tenantId, span),
                savings.listAsOf(tenantId, span.to()),
                analytics.savingsByDay(tenantId, span),
                before == null ? List.of() : analytics.savingsByDay(tenantId, before),
                analytics.firstRecords(tenantId));
        return new Report(period, before, step, data.currencies().stream().map(data::report).toList());
    }

    private static ReportPeriod period(Request request, LocalDate today) {
        LocalDate latest = today.plusDays(1);
        ReportPeriod period;
        if (request.period() == Type.CUSTOM) {
            if (request.from() == null || request.to() == null) {
                throw TransactionException.invalid("Choose both a start date and an end date.");
            }
            requireKnown(request.from(), latest);
            requireKnown(request.to(), latest);
            if (request.from().isAfter(request.to())) {
                throw TransactionException.invalid("The start date must not be after the end date.");
            }
            if (request.from().isBefore(request.to().minusYears(MAX_YEARS))) {
                throw TransactionException.invalid("Choose a period of up to " + MAX_YEARS + " years.");
            }
            period = ReportPeriod.custom(request.from(), request.to());
        } else {
            LocalDate date = request.date() == null ? today : request.date();
            requireKnown(date, latest);
            period = ReportPeriod.around(request.period(), date, today);
        }
        return period;
    }

    private static void requireKnown(LocalDate date, LocalDate latest) {
        if (date.isAfter(latest)) {
            throw TransactionException.invalid("Choose dates that are not in the future.");
        }
        if (date.isBefore(EARLIEST)) {
            throw TransactionException.invalid("Choose dates from " + EARLIEST.getYear() + " onwards.");
        }
    }

    private static Step step(Step wanted, ReportPeriod period) {
        if (wanted == null) {
            return FlowSeries.stepFor(period.from(), period.end());
        }
        long days = ChronoUnit.DAYS.between(period.from(), period.end()) + 1;
        if (wanted == Step.DAY && days > MAX_POINTS) {
            throw TransactionException.invalid("Choose weeks or longer steps for a period of more than a year.");
        }
        return wanted;
    }

    /** Everything read for one report, split up by currency. */
    private record Snapshot(
            ReportPeriod period,
            DateSpan span,
            DateSpan before,
            Step step,
            List<FinancialAccount> tracked,
            Map<UUID, BigDecimal> openingBalances,
            Map<UUID, BigDecimal> closingBalances,
            List<DailyFlow> dailyFlows,
            List<Flow> flows,
            List<Flow> earlierFlows,
            List<Movement> movements,
            List<SavingsGoalView> goals,
            List<SavingsDay> savingsDays,
            List<SavingsDay> earlierSavingsDays,
            Map<String, LocalDate> firstRecords) {

        /** Those with the most accounts come first. */
        List<String> currencies() {
            TreeSet<String> currencies = new TreeSet<>();
            shownAccounts().forEach(account -> currencies.add(account.currency()));
            flows.forEach(flow -> currencies.add(flow.currency()));
            earlierFlows.forEach(flow -> currencies.add(flow.currency()));
            savingsDays.forEach(day -> currencies.add(day.currency()));
            goals.stream().filter(goal -> goal.goal().status() != SavingsGoalStatus.CANCELLED
                            || goal.progress().saved().signum() != 0)
                    .forEach(goal -> currencies.add(goal.goal().currency()));
            return currencies.stream()
                    .sorted(Comparator.comparingLong((String currency) -> tracked.stream()
                            .filter(account -> !removed(account) && account.currency().equals(currency))
                            .count()).reversed())
                    .toList();
        }

        /** Accounts that existed by the end of the period, and removed ones that something happened on. */
        private List<FinancialAccount> shownAccounts() {
            return tracked.stream()
                    .filter(account -> removed(account)
                            ? movements.stream().anyMatch(movement -> movement.accountId().equals(account.id()))
                            : closingBalances.containsKey(account.id())
                                    || !account.createdAt().toLocalDate().isAfter(span.to()))
                    .toList();
        }

        CurrencyReport report(String currency) {
            LocalDate first = firstRecords.get(currency);
            boolean compared = before != null && first != null && !first.isAfter(before.to());
            Side income = side(currency, true, compared);
            Side expenses = side(currency, false, compared);
            Compared net = new Compared(
                    income.total().now().subtract(expenses.total().now()),
                    compared ? income.total().before().subtract(expenses.total().before()) : null);
            Savings saved = savings(currency, compared);
            return new CurrencyReport(
                    currency, compared, income, expenses, net,
                    Compared.percent(net.now(), income.total().now()),
                    series(currency, saved.opening()), balances(currency), saved);
        }

        private Side side(String currency, boolean income, boolean compared) {
            List<Flow> now = only(flows, currency, income);
            List<Flow> earlier = compared ? only(earlierFlows, currency, income) : null;
            Compared total = new Compared(
                    sum(now, Flow::amount), earlier == null ? null : sum(earlier, Flow::amount));
            Map<UUID, FinancialAccount> known = new HashMap<>();
            tracked.forEach(account -> known.put(account.id(), account));
            return new Side(
                    total,
                    lines(now, earlier, total.now(), Flow::categoryId, Flow::categoryName, id -> false),
                    lines(now, earlier, total.now(), Flow::accountId,
                            flow -> known.get(flow.accountId()).name(), id -> removed(known.get(id))));
        }

        private static List<Flow> only(List<Flow> flows, String currency, boolean income) {
            return flows.stream().filter(flow -> flow.income() == income && flow.currency().equals(currency)).toList();
        }

        /** Largest first. A category or account that only the earlier period used is kept, at zero. */
        private static List<Line> lines(
                List<Flow> now,
                List<Flow> earlier,
                BigDecimal total,
                Function<Flow, UUID> id,
                Function<Flow, String> name,
                Function<UUID, Boolean> removed) {
            Map<UUID, String> names = new LinkedHashMap<>();
            Map<UUID, BigDecimal> amounts = new HashMap<>();
            Map<UUID, BigDecimal> earlierAmounts = new HashMap<>();
            for (Flow flow : now) {
                names.putIfAbsent(id.apply(flow), name.apply(flow));
                amounts.merge(id.apply(flow), flow.amount(), BigDecimal::add);
            }
            for (Flow flow : earlier == null ? List.<Flow>of() : earlier) {
                names.putIfAbsent(id.apply(flow), name.apply(flow));
                earlierAmounts.merge(id.apply(flow), flow.amount(), BigDecimal::add);
            }
            List<Line> lines = new ArrayList<>();
            names.forEach((key, label) -> {
                BigDecimal amount = amounts.getOrDefault(key, BigDecimal.ZERO);
                lines.add(new Line(
                        key, label, removed.apply(key),
                        new Compared(amount,
                                earlier == null ? null : earlierAmounts.getOrDefault(key, BigDecimal.ZERO)),
                        Compared.percent(amount, total)));
            });
            lines.sort(Comparator.comparing((Line line) -> line.amount().now()).reversed()
                    .thenComparing(line -> line.amount().before(),
                            Comparator.nullsLast(Comparator.reverseOrder()))
                    .thenComparing(Line::name, Comparator.nullsLast(Comparator.naturalOrder())));
            return lines;
        }

        private List<Point> series(String currency, BigDecimal opening) {
            List<DailyFlow> days = dailyFlows.stream().filter(flow -> flow.currency().equals(currency)).toList();
            List<SavingsDay> moves =
                    savingsDays.stream().filter(day -> day.currency().equals(currency)).toList();
            LocalDate end = period.end();
            if (!days.isEmpty() && days.get(days.size() - 1).day().isAfter(end)) {
                end = days.get(days.size() - 1).day();
            }
            if (!moves.isEmpty() && moves.get(moves.size() - 1).day().isAfter(end)) {
                end = moves.get(moves.size() - 1).day();
            }
            List<Point> points = new ArrayList<>();
            BigDecimal saved = opening;
            for (FlowSeries.Point point : FlowSeries.of(period.from(), end, step, days).points()) {
                List<SavingsDay> inStep = moves.stream()
                        .filter(day -> !day.day().isBefore(point.from()) && !day.day().isAfter(point.to()))
                        .toList();
                BigDecimal contributed = sum(inStep, SavingsDay::contributed);
                BigDecimal withdrawn = sum(inStep, SavingsDay::withdrawn);
                saved = saved.add(contributed).subtract(withdrawn);
                points.add(new Point(point.from(), point.to(), point.income(), point.expenses(),
                        contributed, withdrawn, saved));
            }
            return points;
        }

        private Balances balances(String currency) {
            List<FinancialAccount> shown =
                    shownAccounts().stream().filter(account -> account.currency().equals(currency)).toList();
            List<FinancialAccount> kept = shown.stream().filter(account -> !removed(account)).toList();
            BigDecimal held = sum(kept, account -> balance(closingBalances, account).max(BigDecimal.ZERO));
            return new Balances(
                    sum(kept, account -> balance(openingBalances, account)),
                    sum(kept, account -> balance(closingBalances, account)),
                    shown.stream()
                            .map(account -> activity(account, held))
                            .sorted(Comparator.comparing(AccountActivity::removed)
                                    .thenComparing(AccountActivity::closing, Comparator.reverseOrder())
                                    .thenComparing(item -> item.account().name()))
                            .toList());
        }

        private AccountActivity activity(FinancialAccount account, BigDecimal held) {
            Map<Kind, BigDecimal> byKind = new EnumMap<>(Kind.class);
            movements.stream().filter(movement -> movement.accountId().equals(account.id()))
                    .forEach(movement -> byKind.put(movement.kind(), movement.amount()));
            BigDecimal closing = balance(closingBalances, account);
            return new AccountActivity(
                    account, removed(account), balance(openingBalances, account), byKind, closing,
                    removed(account) || closing.signum() <= 0 ? null : Compared.percent(closing, held));
        }

        private Savings savings(String currency, boolean compared) {
            List<SavingsDay> days =
                    savingsDays.stream().filter(day -> day.currency().equals(currency)).toList();
            List<GoalActivity> activities = goals.stream()
                    .filter(view -> view.goal().currency().equals(currency))
                    .map(view -> goal(view, days.stream()
                            .filter(day -> day.goalId().equals(view.goal().id())).toList()))
                    .filter(goal -> goal.goal().status() != SavingsGoalStatus.CANCELLED
                            || goal.opening().signum() != 0
                            || goal.contributed().signum() != 0
                            || goal.closing().signum() != 0)
                    .toList();
            List<SavingsDay> earlierDays =
                    earlierSavingsDays.stream().filter(day -> day.currency().equals(currency)).toList();
            BigDecimal contributed = sum(days, SavingsDay::contributed);
            BigDecimal withdrawn = sum(days, SavingsDay::withdrawn);
            BigDecimal closing = sum(activities, GoalActivity::closing);
            return new Savings(
                    closing.subtract(contributed).add(withdrawn),
                    new Compared(contributed,
                            compared ? sum(earlierDays, SavingsDay::contributed) : null),
                    new Compared(withdrawn,
                            compared ? sum(earlierDays, SavingsDay::withdrawn) : null),
                    closing,
                    activities);
        }

        private static GoalActivity goal(SavingsGoalView view, List<SavingsDay> days) {
            BigDecimal contributed = sum(days, SavingsDay::contributed);
            BigDecimal withdrawn = sum(days, SavingsDay::withdrawn);
            BigDecimal closing = view.progress().saved();
            return new GoalActivity(
                    view.goal(),
                    closing.subtract(contributed).add(withdrawn),
                    contributed,
                    withdrawn,
                    closing,
                    view.progress().percentComplete());
        }

        private static boolean removed(FinancialAccount account) {
            return account.status() == AccountStatus.ARCHIVED;
        }

        private static BigDecimal balance(Map<UUID, BigDecimal> balances, FinancialAccount account) {
            return balances.getOrDefault(account.id(), BigDecimal.ZERO);
        }

        private static <T> BigDecimal sum(Collection<T> items, Function<T, BigDecimal> amount) {
            return items.stream().map(amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        }
    }
}
