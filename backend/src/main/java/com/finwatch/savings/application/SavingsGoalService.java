package com.finwatch.savings.application;

import com.finwatch.ledger.application.IdempotentSubmission;
import com.finwatch.ledger.application.TransactionException;
import com.finwatch.savings.application.SavingsGoalPostingService.Result;
import com.finwatch.savings.application.SavingsGoalRepository.FundedGoal;
import com.finwatch.savings.application.SavingsGoalRepository.Movement;
import com.finwatch.savings.domain.SavingsGoalStatus;
import com.finwatch.savings.domain.SavingsProgress;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

/** Savings use cases. Changes run in {@link SavingsGoalPostingService}, retried here if they collide. */
@Service
public class SavingsGoalService {
    private final SavingsGoalPostingService posting;
    private final SavingsGoalRepository goals;

    SavingsGoalService(SavingsGoalPostingService posting, SavingsGoalRepository goals) {
        this.posting = posting;
        this.goals = goals;
    }

    public List<SavingsGoalView> list(UUID tenantId) {
        return listAsOf(tenantId, null);
    }

    /** Goals and their progress at the end of {@code asOf}, or now when it is null. Statuses are current. */
    public List<SavingsGoalView> listAsOf(UUID tenantId, LocalDate asOf) {
        LocalDate day = asOf == null ? LocalDate.now(ZoneOffset.UTC) : asOf;
        return goals.findAll(tenantId, asOf).stream()
                .filter(funded -> asOf == null
                        || funded.saved().signum() != 0
                        || !funded.goal().createdAt().toLocalDate().isAfter(asOf))
                .map(funded -> view(funded, day))
                .toList();
    }

    public SavingsGoalView get(UUID tenantId, UUID goalId) {
        return goals.find(tenantId, goalId).map(SavingsGoalService::view)
                .orElseThrow(SavingsGoalService::goalNotFound);
    }

    public Submitted create(CreateGoal command) {
        CreateGoal scoped = new CreateGoal(command.tenantId(), command.actorId(),
                IdempotentSubmission.clientKey(command.idempotencyKey()), command.currency(),
                command.details().normalized());
        return submit(command.tenantId(), () -> posting.create(scoped));
    }

    public SavingsGoalView update(UUID tenantId, UUID actorId, UUID goalId, GoalDetails details) {
        posting.update(tenantId, actorId, goalId, details.normalized());
        return get(tenantId, goalId);
    }

    public SavingsGoalView changeStatus(UUID tenantId, UUID actorId, UUID goalId, SavingsGoalStatus status) {
        posting.changeStatus(tenantId, actorId, goalId, status);
        return get(tenantId, goalId);
    }

    public Submitted move(MoveMoney command) {
        MoveMoney scoped = new MoveMoney(command.tenantId(), command.actorId(),
                IdempotentSubmission.clientKey(command.idempotencyKey()), command.goalId(), command.toGoal(),
                command.accountId(), command.amount(), command.currency(), command.occurredOn());
        return submit(command.tenantId(), () -> posting.move(scoped));
    }

    public MovementPage movements(UUID tenantId, UUID goalId, int page, int size) {
        get(tenantId, goalId);
        return new MovementPage(goals.findMovements(tenantId, goalId, size, (long) page * size), page, size,
                goals.countMovements(tenantId, goalId));
    }

    private Submitted submit(UUID tenantId, Supplier<Result> action) {
        Result result = IdempotentSubmission.withRetry(action);
        return new Submitted(get(tenantId, result.goalId()), result.replayed());
    }

    private static SavingsGoalView view(FundedGoal funded) {
        return view(funded, LocalDate.now(ZoneOffset.UTC));
    }

    private static SavingsGoalView view(FundedGoal funded, LocalDate day) {
        return new SavingsGoalView(funded.goal(), funded.fundingAccountName(), SavingsProgress.of(
                funded.goal(), funded.contributed(), funded.withdrawn(), day));
    }

    static TransactionException goalNotFound() {
        return TransactionException.notFound("Savings goal not found.");
    }

    public record GoalDetails(
            String name, String description, BigDecimal targetAmount, LocalDate targetDate, UUID fundingAccountId) {
        private GoalDetails normalized() {
            String text = description == null || description.isBlank() ? null : description.trim();
            return new GoalDetails(name.trim(), text, targetAmount, targetDate, fundingAccountId);
        }
    }

    public record CreateGoal(
            UUID tenantId, UUID actorId, String idempotencyKey, String currency, GoalDetails details) {
    }

    public record MoveMoney(
            UUID tenantId,
            UUID actorId,
            String idempotencyKey,
            UUID goalId,
            boolean toGoal,
            UUID accountId,
            BigDecimal amount,
            String currency,
            LocalDate occurredOn) {
    }

    public record Submitted(SavingsGoalView goal, boolean replayed) {
    }

    public record MovementPage(List<Movement> items, int page, int size, long totalItems) {
    }
}
