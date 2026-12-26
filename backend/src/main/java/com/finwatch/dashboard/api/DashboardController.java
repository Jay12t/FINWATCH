package com.finwatch.dashboard.api;

import com.finwatch.account.domain.AccountType;
import com.finwatch.dashboard.application.Dashboard;
import com.finwatch.dashboard.application.Dashboard.CurrencySummary;
import com.finwatch.dashboard.application.DashboardService;
import com.finwatch.dashboard.application.FlowSeries;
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
@RequestMapping("/api/v1/dashboard")
public class DashboardController {
    private final DashboardService service;

    public DashboardController(DashboardService service) {
        this.service = service;
    }

    /** Both dates are inclusive. Leave out {@code to} for a period that runs up to now. */
    @GetMapping
    public DashboardResponse get(
            @RequestParam LocalDate from,
            @RequestParam(required = false) LocalDate to,
            Authentication authentication) {
        if (authentication == null
                || !(authentication.getPrincipal() instanceof FinwatchUserPrincipal principal)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "An authenticated user is required");
        }
        return DashboardResponse.from(service.get(principal.tenantId(), from, to));
    }

    private static String plain(BigDecimal amount) {
        return amount == null ? null : amount.stripTrailingZeros().toPlainString();
    }

    public record DashboardResponse(
            LocalDate from,
            LocalDate to,
            int totalAccounts,
            int activeAccounts,
            int excludedAccounts,
            int activeGoals,
            List<CurrencyResponse> currencies,
            List<GoalResponse> goals) {
        private static DashboardResponse from(Dashboard dashboard) {
            return new DashboardResponse(
                    dashboard.from(), dashboard.to(), dashboard.totalAccounts(), dashboard.activeAccounts(),
                    dashboard.excludedAccounts(), dashboard.activeGoals(),
                    dashboard.currencies().stream().map(CurrencyResponse::from).toList(),
                    dashboard.openGoals().stream()
                            .map(view -> new GoalResponse(
                                    view.goal().id(), view.goal().name(), view.goal().status(),
                                    view.goal().currency(), plain(view.progress().saved()),
                                    plain(view.goal().targetAmount()), plain(view.progress().percentComplete())))
                            .toList());
        }
    }

    public record CurrencyResponse(
            String currency,
            String balance,
            String income,
            String expenses,
            String netCashFlow,
            String saved,
            FlowSeries.Step step,
            List<PointResponse> series,
            List<CandleResponse> candles,
            List<SpendingResponse> spending,
            List<AccountResponse> accounts) {
        private static CurrencyResponse from(CurrencySummary summary) {
            return new CurrencyResponse(
                    summary.currency(), plain(summary.balance()), plain(summary.income()),
                    plain(summary.expenses()), plain(summary.netCashFlow()), plain(summary.saved()),
                    summary.series().step(),
                    summary.series().points().stream()
                            .map(point -> new PointResponse(
                                    point.from(), point.to(), plain(point.income()), plain(point.expenses())))
                            .toList(),
                    summary.candles().stream()
                            .map(candle -> new CandleResponse(
                                    candle.step().from(), candle.step().to(), plain(candle.open()),
                                    plain(candle.high()), plain(candle.low()), plain(candle.close())))
                            .toList(),
                    summary.spending().stream()
                            .map(item -> new SpendingResponse(
                                    item.categoryId(), item.categoryName(), plain(item.amount()),
                                    plain(item.percent())))
                            .toList(),
                    summary.accounts().stream()
                            .map(item -> new AccountResponse(
                                    item.account().id(), item.account().name(), item.account().type(),
                                    plain(item.balance()), plain(item.percent())))
                            .toList());
        }
    }

    public record PointResponse(LocalDate from, LocalDate to, String income, String expenses) {
    }

    /** The total balance when the step began and ended, and the most and least it reached between. */
    public record CandleResponse(
            LocalDate from, LocalDate to, String open, String high, String low, String close) {
    }

    public record SpendingResponse(UUID categoryId, String categoryName, String amount, String percent) {
    }

    public record AccountResponse(UUID id, String name, AccountType type, String balance, String percent) {
    }

    public record GoalResponse(
            UUID id, String name, SavingsGoalStatus status, String currency,
            String savedAmount, String targetAmount, String percentComplete) {
    }
}
