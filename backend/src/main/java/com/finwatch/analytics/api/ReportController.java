package com.finwatch.analytics.api;

import com.finwatch.account.domain.AccountType;
import com.finwatch.analytics.application.AnalyticsRepository.Kind;
import com.finwatch.analytics.application.Report;
import com.finwatch.analytics.application.Report.AccountActivity;
import com.finwatch.analytics.application.Report.CurrencyReport;
import com.finwatch.analytics.application.Report.GoalActivity;
import com.finwatch.analytics.application.Report.Line;
import com.finwatch.analytics.application.Report.Side;
import com.finwatch.analytics.application.ReportService;
import com.finwatch.analytics.domain.Compared;
import com.finwatch.analytics.domain.DateSpan;
import com.finwatch.analytics.domain.ReportPeriod.Comparison;
import com.finwatch.analytics.domain.ReportPeriod.Type;
import com.finwatch.dashboard.application.FlowSeries.Step;
import com.finwatch.identity.application.FinwatchUserPrincipal;
import com.finwatch.savings.domain.SavingsGoalStatus;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Money is returned as decimal strings so JavaScript clients do not lose precision. */
@RestController
@RequestMapping("/api/v1/reports")
public class ReportController {
    private final ReportService service;

    public ReportController(ReportService service) {
        this.service = service;
    }

    /**
     * {@code date} is any day in the wanted day, week, month, quarter or year, and today when left out.
     * A CUSTOM period needs {@code from} and {@code to} instead, both inclusive.
     */
    @GetMapping
    public ReportResponse get(
            @RequestParam Type period,
            @RequestParam(required = false) LocalDate date,
            @RequestParam(required = false) LocalDate from,
            @RequestParam(required = false) LocalDate to,
            @RequestParam(required = false) Step step,
            @RequestParam(defaultValue = "PREVIOUS") Comparison compare,
            Authentication authentication) {
        if (authentication == null
                || !(authentication.getPrincipal() instanceof FinwatchUserPrincipal principal)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "An authenticated user is required");
        }
        return ReportResponse.from(service.get(
                principal.tenantId(), new ReportService.Request(period, date, from, to, step, compare)));
    }

    private static String plain(BigDecimal amount) {
        return amount == null ? null : amount.stripTrailingZeros().toPlainString();
    }

    /**
     * @param to the last day of the whole period
     * @param end the last day that has come so far
     */
    public record ReportResponse(
            Type period,
            LocalDate from,
            LocalDate to,
            LocalDate end,
            boolean finished,
            DateSpan comparedWith,
            Step step,
            List<CurrencyResponse> currencies) {
        private static ReportResponse from(Report report) {
            return new ReportResponse(
                    report.period().type(), report.period().from(), report.period().to(), report.period().end(),
                    report.period().finished(), report.comparedWith(), report.step(),
                    report.currencies().stream().map(CurrencyResponse::from).toList());
        }
    }

    /** @param compared false when there were no records in this currency to compare with */
    public record CurrencyResponse(
            String currency,
            boolean compared,
            SideResponse income,
            SideResponse expenses,
            ComparedResponse netCashFlow,
            String keptPercent,
            List<PointResponse> series,
            BalancesResponse balances,
            SavingsResponse savings) {
        private static CurrencyResponse from(CurrencyReport report) {
            return new CurrencyResponse(
                    report.currency(), report.compared(), SideResponse.from(report.income()),
                    SideResponse.from(report.expenses()), ComparedResponse.from(report.netCashFlow()),
                    plain(report.keptPercent()),
                    report.series().stream()
                            .map(point -> new PointResponse(
                                    point.from(), point.to(), plain(point.income()), plain(point.expenses()),
                                    plain(point.income().subtract(point.expenses())), plain(point.contributed()),
                                    plain(point.withdrawn()), plain(point.saved())))
                            .toList(),
                    new BalancesResponse(
                            plain(report.balances().opening()), plain(report.balances().closing()),
                            report.balances().accounts().stream().map(AccountResponse::from).toList()),
                    new SavingsResponse(
                            plain(report.savings().opening()), ComparedResponse.from(report.savings().contributed()),
                            ComparedResponse.from(report.savings().withdrawn()), plain(report.savings().closing()),
                            report.savings().goals().stream().map(GoalResponse::from).toList()));
        }
    }

    /** The last three are null when there is nothing to compare with. */
    public record ComparedResponse(String amount, String before, String change, String changePercent) {
        private static ComparedResponse from(Compared compared) {
            return new ComparedResponse(plain(compared.now()), plain(compared.before()),
                    plain(compared.change()), plain(compared.changePercent()));
        }
    }

    public record SideResponse(ComparedResponse total, List<LineResponse> categories, List<LineResponse> accounts) {
        private static SideResponse from(Side side) {
            return new SideResponse(ComparedResponse.from(side.total()),
                    side.categories().stream().map(LineResponse::from).toList(),
                    side.accounts().stream().map(LineResponse::from).toList());
        }
    }

    /** The id and name are null for transactions without a category. */
    public record LineResponse(
            UUID id, String name, boolean removed, ComparedResponse amount, String percent) {
        private static LineResponse from(Line line) {
            return new LineResponse(line.id(), line.name(), line.removed(),
                    ComparedResponse.from(line.amount()), plain(line.percent()));
        }
    }

    public record PointResponse(
            LocalDate from, LocalDate to, String income, String expenses, String net,
            String contributed, String withdrawn, String saved) {
    }

    public record BalancesResponse(String opening, String closing, List<AccountResponse> accounts) {
    }

    /** The opening balance and every movement add up to the closing balance. Money going out is negative. */
    public record AccountResponse(
            UUID id, String name, AccountType type, boolean removed, String opening, MovementsResponse movements,
            String closing, String percent) {
        private static AccountResponse from(AccountActivity activity) {
            return new AccountResponse(
                    activity.account().id(), activity.account().name(), activity.account().type(),
                    activity.removed(), plain(activity.opening()),
                    new MovementsResponse(
                            moved(activity, Kind.INCOME), moved(activity, Kind.EXPENSE),
                            moved(activity, Kind.TRANSFER_IN), moved(activity, Kind.TRANSFER_OUT),
                            moved(activity, Kind.TO_SAVINGS), moved(activity, Kind.FROM_SAVINGS),
                            moved(activity, Kind.OPENING), moved(activity, Kind.CORRECTION),
                            moved(activity, Kind.REVERSED)),
                    plain(activity.closing()), plain(activity.percent()));
        }

        private static String moved(AccountActivity activity, Kind kind) {
            return plain(activity.movements().getOrDefault(kind, BigDecimal.ZERO));
        }
    }

    public record MovementsResponse(
            String income, String expenses, String transfersIn, String transfersOut, String toSavings,
            String fromSavings, String startingBalance, String corrections, String reversed) {
    }

    public record SavingsResponse(
            String opening, ComparedResponse contributed, ComparedResponse withdrawn, String closing,
            List<GoalResponse> goals) {
    }

    public record GoalResponse(
            UUID id, String name, SavingsGoalStatus status, String targetAmount, LocalDate targetDate,
            String opening, String contributed, String withdrawn, String closing, String percentComplete) {
        private static GoalResponse from(GoalActivity activity) {
            return new GoalResponse(
                    activity.goal().id(), activity.goal().name(), activity.goal().status(),
                    plain(activity.goal().targetAmount()), activity.goal().targetDate(),
                    plain(activity.opening()), plain(activity.contributed()), plain(activity.withdrawn()),
                    plain(activity.closing()), plain(activity.percentComplete()));
        }
    }
}
