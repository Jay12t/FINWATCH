package com.finwatch.savings.api;

import com.finwatch.identity.application.FinwatchUserPrincipal;
import com.finwatch.savings.application.SavingsGoalRepository.Movement;
import com.finwatch.savings.application.SavingsGoalService;
import com.finwatch.savings.application.SavingsGoalService.CreateGoal;
import com.finwatch.savings.application.SavingsGoalService.GoalDetails;
import com.finwatch.savings.application.SavingsGoalService.MoveMoney;
import com.finwatch.savings.application.SavingsGoalService.MovementPage;
import com.finwatch.savings.application.SavingsGoalService.Submitted;
import com.finwatch.savings.application.SavingsGoalView;
import com.finwatch.savings.domain.SavingsGoal;
import com.finwatch.savings.domain.SavingsGoalStatus;
import com.finwatch.savings.domain.SavingsProgress;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

/** Money is returned as decimal strings so JavaScript clients do not lose precision. */
@RestController
@RequestMapping("/api/v1/savings-goals")
public class SavingsGoalController {
    private static final String IDEMPOTENCY_KEY = "Idempotency-Key";
    private static final int MAX_PAGE_SIZE = 100;

    private final SavingsGoalService service;

    public SavingsGoalController(SavingsGoalService service) {
        this.service = service;
    }

    @GetMapping
    public OverviewResponse overview(Authentication authentication) {
        return OverviewResponse.from(service.list(principal(authentication).tenantId()));
    }

    @GetMapping("/{goalId}")
    public GoalResponse get(@PathVariable UUID goalId, Authentication authentication) {
        return GoalResponse.from(service.get(principal(authentication).tenantId(), goalId));
    }

    /** Returns 201 for a new goal and 200 when the same submission had already created it. */
    @PostMapping
    public ResponseEntity<GoalResponse> create(
            @RequestHeader(IDEMPOTENCY_KEY) String idempotencyKey,
            @Valid @RequestBody CreateGoalRequest request,
            Authentication authentication) {
        FinwatchUserPrincipal principal = principal(authentication);
        return response(service.create(new CreateGoal(
                principal.tenantId(), principal.userId(), idempotencyKey, request.currency(),
                new GoalDetails(request.name(), request.description(), request.targetAmount(),
                        request.targetDate(), request.fundingAccountId()))));
    }

    @PutMapping("/{goalId}")
    public GoalResponse update(
            @PathVariable UUID goalId,
            @Valid @RequestBody UpdateGoalRequest request,
            Authentication authentication) {
        FinwatchUserPrincipal principal = principal(authentication);
        return GoalResponse.from(service.update(principal.tenantId(), principal.userId(), goalId,
                new GoalDetails(request.name(), request.description(), request.targetAmount(),
                        request.targetDate(), request.fundingAccountId())));
    }

    @PatchMapping("/{goalId}/status")
    public GoalResponse changeStatus(
            @PathVariable UUID goalId,
            @Valid @RequestBody ChangeStatusRequest request,
            Authentication authentication) {
        FinwatchUserPrincipal principal = principal(authentication);
        return GoalResponse.from(service.changeStatus(
                principal.tenantId(), principal.userId(), goalId, request.status()));
    }

    @PostMapping("/{goalId}/contributions")
    public ResponseEntity<GoalResponse> contribute(
            @PathVariable UUID goalId,
            @RequestHeader(IDEMPOTENCY_KEY) String idempotencyKey,
            @Valid @RequestBody MoveMoneyRequest request,
            Authentication authentication) {
        return move(goalId, true, idempotencyKey, request, authentication);
    }

    @PostMapping("/{goalId}/withdrawals")
    public ResponseEntity<GoalResponse> withdraw(
            @PathVariable UUID goalId,
            @RequestHeader(IDEMPOTENCY_KEY) String idempotencyKey,
            @Valid @RequestBody MoveMoneyRequest request,
            Authentication authentication) {
        return move(goalId, false, idempotencyKey, request, authentication);
    }

    @GetMapping("/{goalId}/movements")
    public MovementsResponse movements(
            @PathVariable UUID goalId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size,
            Authentication authentication) {
        if (page < 0 || size < 1 || size > MAX_PAGE_SIZE) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Use a page of 0 or more and a size from 1 to " + MAX_PAGE_SIZE + ".");
        }
        return MovementsResponse.from(
                service.movements(principal(authentication).tenantId(), goalId, page, size));
    }

    private ResponseEntity<GoalResponse> move(
            UUID goalId, boolean toGoal, String key, MoveMoneyRequest request, Authentication authentication) {
        FinwatchUserPrincipal principal = principal(authentication);
        return response(service.move(new MoveMoney(
                principal.tenantId(), principal.userId(), key, goalId, toGoal,
                request.accountId(), request.amount(), request.currency(), request.occurredOn())));
    }

    private static ResponseEntity<GoalResponse> response(Submitted submitted) {
        return ResponseEntity.status(submitted.replayed() ? HttpStatus.OK : HttpStatus.CREATED)
                .body(GoalResponse.from(submitted.goal()));
    }

    private static FinwatchUserPrincipal principal(Authentication authentication) {
        if (authentication == null
                || !(authentication.getPrincipal() instanceof FinwatchUserPrincipal principal)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "An authenticated user is required");
        }
        return principal;
    }

    private static String plain(BigDecimal amount) {
        return amount == null ? null : amount.stripTrailingZeros().toPlainString();
    }

    public record CreateGoalRequest(
            @NotBlank @Size(max = 100) String name,
            @Size(max = 500) String description,
            @NotNull @Positive @Digits(integer = 16, fraction = 8) BigDecimal targetAmount,
            @NotBlank @Pattern(regexp = "[A-Z0-9]{3,12}") String currency,
            @NotNull LocalDate targetDate,
            @NotNull UUID fundingAccountId) {
    }

    /** The currency is fixed when a goal is created, so it cannot be sent here. */
    public record UpdateGoalRequest(
            @NotBlank @Size(max = 100) String name,
            @Size(max = 500) String description,
            @NotNull @Positive @Digits(integer = 16, fraction = 8) BigDecimal targetAmount,
            @NotNull LocalDate targetDate,
            @NotNull UUID fundingAccountId) {
    }

    public record ChangeStatusRequest(@NotNull SavingsGoalStatus status) {
    }

    public record MoveMoneyRequest(
            @NotNull UUID accountId,
            @NotNull @Positive @Digits(integer = 16, fraction = 8) BigDecimal amount,
            @NotBlank @Pattern(regexp = "[A-Z0-9]{3,12}") String currency,
            @NotNull LocalDate occurredOn) {
    }

    public record GoalResponse(
            UUID id,
            String name,
            String description,
            SavingsGoalStatus status,
            String currency,
            String targetAmount,
            String savedAmount,
            String contributedAmount,
            String withdrawnAmount,
            String remainingAmount,
            String percentComplete,
            LocalDate targetDate,
            long daysRemaining,
            String suggestedMonthlyContribution,
            UUID fundingAccountId,
            String fundingAccountName,
            LocalDateTime completedAt,
            LocalDateTime createdAt,
            LocalDateTime updatedAt) {
        private static GoalResponse from(SavingsGoalView view) {
            SavingsGoal goal = view.goal();
            SavingsProgress progress = view.progress();
            return new GoalResponse(
                    goal.id(), goal.name(), goal.description(), goal.status(), goal.currency(),
                    plain(goal.targetAmount()), plain(progress.saved()), plain(progress.contributed()),
                    plain(progress.withdrawn()), plain(progress.remaining()), plain(progress.percentComplete()),
                    goal.targetDate(), progress.daysRemaining(), plain(progress.suggestedMonthlyContribution()),
                    goal.fundingAccountId(), view.fundingAccountName(),
                    goal.completedAt(), goal.createdAt(), goal.updatedAt());
        }
    }

    /**
     * Money in goals, per currency because amounts in different currencies cannot be added.
     * {@code remainingAmount} covers active and paused goals only.
     */
    public record TotalResponse(String currency, String savedAmount, String remainingAmount) {
    }

    public record OverviewResponse(List<GoalResponse> goals, List<TotalResponse> totals) {
        private static OverviewResponse from(List<SavingsGoalView> views) {
            Map<String, BigDecimal[]> sums = new TreeMap<>();
            for (SavingsGoalView view : views) {
                if (view.goal().status() == SavingsGoalStatus.CANCELLED) {
                    continue;
                }
                BigDecimal[] sum = sums.computeIfAbsent(
                        view.goal().currency(), currency -> new BigDecimal[] {BigDecimal.ZERO, BigDecimal.ZERO});
                sum[0] = sum[0].add(view.progress().saved());
                sum[1] = sum[1].add(view.progress().remaining());
            }
            List<TotalResponse> totals = new ArrayList<>();
            sums.forEach((currency, sum) ->
                    totals.add(new TotalResponse(currency, plain(sum[0]), plain(sum[1]))));
            return new OverviewResponse(views.stream().map(GoalResponse::from).toList(), totals);
        }
    }

    public record MovementResponse(
            UUID transactionId,
            Movement.Kind kind,
            String amount,
            String currency,
            UUID accountId,
            String accountName,
            LocalDate occurredOn,
            LocalDateTime postedAt) {
    }

    public record MovementsResponse(List<MovementResponse> items, int page, int size, long totalItems) {
        private static MovementsResponse from(MovementPage movements) {
            return new MovementsResponse(
                    movements.items().stream()
                            .map(item -> new MovementResponse(
                                    item.transactionId(), item.kind(), plain(item.amount()), item.currency(),
                                    item.accountId(), item.accountName(), item.occurredOn(), item.postedAt()))
                            .toList(),
                    movements.page(), movements.size(), movements.totalItems());
        }
    }
}
