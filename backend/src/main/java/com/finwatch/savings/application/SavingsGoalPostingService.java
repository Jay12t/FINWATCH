package com.finwatch.savings.application;

import com.finwatch.account.application.FinancialAccountService;
import com.finwatch.account.domain.AccountClass;
import com.finwatch.account.domain.AccountStatus;
import com.finwatch.account.domain.FinancialAccount;
import com.finwatch.ledger.application.IdempotentSubmission;
import com.finwatch.ledger.application.LedgerPostingService;
import com.finwatch.ledger.application.LedgerPostingService.SavingsTransfer;
import com.finwatch.ledger.application.TransactionException;
import com.finwatch.savings.application.SavingsGoalRepository.FundedGoal;
import com.finwatch.savings.application.SavingsGoalRepository.StoredRequest;
import com.finwatch.savings.application.SavingsGoalService.CreateGoal;
import com.finwatch.savings.application.SavingsGoalService.GoalDetails;
import com.finwatch.savings.application.SavingsGoalService.MoveMoney;
import com.finwatch.savings.domain.SavingsGoal;
import com.finwatch.savings.domain.SavingsGoalStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Each method is one database transaction. Money movements lock the account first and the goal
 * second, always in that order, so concurrent requests cannot deadlock or overdraw either one.
 */
@Service
@Transactional
class SavingsGoalPostingService {
    private static final int MAX_YEARS_AHEAD = 100;

    private final SavingsGoalRepository goals;
    private final FinancialAccountService accounts;
    private final LedgerPostingService ledger;

    SavingsGoalPostingService(
            SavingsGoalRepository goals, FinancialAccountService accounts, LedgerPostingService ledger) {
        this.goals = goals;
        this.accounts = accounts;
        this.ledger = ledger;
    }

    /** Returns the goal's ID and whether an identical earlier submission had already created it. */
    Result create(CreateGoal command) {
        GoalDetails details = command.details();
        byte[] hash = IdempotentSubmission.hash(
                "SAVINGS_GOAL", command.actorId(), plain(details.targetAmount()), command.currency(),
                details.targetDate(), details.fundingAccountId(), details.name(), details.description());
        Optional<StoredRequest> stored = goals.findByIdempotencyKey(command.tenantId(), command.idempotencyKey());
        if (stored.isPresent()) {
            IdempotentSubmission.requireSameRequest(stored.get().requestHash(), hash);
            return new Result(stored.get().goalId(), true);
        }

        requireFutureDate(details.targetDate());
        requireUsable(findAccount(command.tenantId(), details.fundingAccountId()), command.currency());
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        SavingsGoal goal = new SavingsGoal(
                UUID.randomUUID(), command.tenantId(), details.name(), details.description(),
                details.targetAmount(), command.currency(), details.targetDate(), details.fundingAccountId(),
                SavingsGoalStatus.ACTIVE, null, now, now);
        goals.create(goal, command.idempotencyKey(), hash);
        audit(goal, command.actorId(), "SAVINGS_GOAL_CREATED");
        return new Result(goal.id(), false);
    }

    void update(UUID tenantId, UUID actorId, UUID goalId, GoalDetails details) {
        SavingsGoal current = lockGoal(tenantId, goalId).goal();
        SavingsGoal updated;
        try {
            updated = current.updateDetails(details.name(), details.description(), details.targetAmount(),
                    details.targetDate(), details.fundingAccountId());
        } catch (IllegalStateException exception) {
            throw TransactionException.conflict(exception.getMessage());
        }
        // Unchanged values stay valid, so an overdue goal can still be renamed.
        if (!details.targetDate().equals(current.targetDate())) {
            requireFutureDate(details.targetDate());
        }
        if (!details.fundingAccountId().equals(current.fundingAccountId())) {
            requireUsable(findAccount(tenantId, details.fundingAccountId()), current.currency());
        }
        goals.update(updated);
        audit(updated, actorId, "SAVINGS_GOAL_UPDATED");
    }

    void changeStatus(UUID tenantId, UUID actorId, UUID goalId, SavingsGoalStatus status) {
        FundedGoal current = lockGoal(tenantId, goalId);
        SavingsGoal updated;
        try {
            updated = current.goal().changeStatus(status, current.saved(), LocalDateTime.now(ZoneOffset.UTC));
        } catch (IllegalStateException exception) {
            throw TransactionException.conflict(exception.getMessage());
        }
        if (updated.status() != current.goal().status()) {
            goals.update(updated);
            audit(updated, actorId, "SAVINGS_GOAL_" + status);
        }
    }

    Result move(MoveMoney command) {
        byte[] hash = IdempotentSubmission.hash(
                command.toGoal() ? "SAVINGS_CONTRIBUTION" : "SAVINGS_WITHDRAWAL",
                command.actorId(), command.goalId(), command.accountId(), plain(command.amount()),
                command.currency(), command.occurredOn());
        FinancialAccount account = ledger.lockAccount(command.tenantId(), command.accountId());
        FundedGoal funded = lockGoal(command.tenantId(), command.goalId());
        if (ledger.findReplay(command.tenantId(), command.idempotencyKey(), hash).isPresent()) {
            return new Result(command.goalId(), true);
        }

        SavingsGoal goal = funded.goal();
        if (!goal.currency().equals(command.currency())) {
            throw TransactionException.invalid("This goal uses " + goal.currency() + ".");
        }
        requireUsable(account, goal.currency());
        ledger.requirePastOrPresent(command.occurredOn());
        if (command.toGoal()) {
            if (!goal.acceptsContributions()) {
                throw TransactionException.conflict("Only active goals can receive money.");
            }
            requireEnough(account.currentBalance(), command.amount(), goal.currency(), "This account has only ");
        } else {
            requireEnough(funded.saved(), command.amount(), goal.currency(), "This goal has only ");
        }

        ledger.transferSavings(
                new SavingsTransfer(
                        command.tenantId(), command.actorId(), goal.id(), account.id(), command.toGoal(),
                        command.amount(),
                        (command.toGoal() ? "Saved to " : "Withdrawn from ") + goal.name(),
                        command.occurredOn()),
                command.idempotencyKey(),
                hash);
        return new Result(goal.id(), false);
    }

    private FundedGoal lockGoal(UUID tenantId, UUID goalId) {
        if (!goals.lock(tenantId, goalId)) {
            throw SavingsGoalService.goalNotFound();
        }
        return goals.find(tenantId, goalId).orElseThrow(SavingsGoalService::goalNotFound);
    }

    private FinancialAccount findAccount(UUID tenantId, UUID accountId) {
        try {
            return accounts.get(tenantId, accountId);
        } catch (FinancialAccountService.AccountNotFoundException exception) {
            throw TransactionException.notFound("Account not found.");
        }
    }

    private static void requireUsable(FinancialAccount account, String currency) {
        if (account.status() != AccountStatus.ACTIVE) {
            throw TransactionException.conflict("Choose an active account.");
        }
        if (account.accountClass() != AccountClass.ASSET) {
            throw TransactionException.invalid("Choose an account that holds money, not a debt.");
        }
        if (!account.currency().equals(currency)) {
            throw TransactionException.invalid(
                    "Choose an account that uses " + currency + ". This one uses " + account.currency() + ".");
        }
    }

    private static void requireEnough(BigDecimal available, BigDecimal amount, String currency, String prefix) {
        if (available.compareTo(amount) < 0) {
            BigDecimal shown = available.stripTrailingZeros();
            throw TransactionException.conflict(prefix + currency + " "
                    + shown.setScale(Math.max(2, shown.scale())).toPlainString() + ".");
        }
    }

    private static void requireFutureDate(LocalDate targetDate) {
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        if (!targetDate.isAfter(today) || targetDate.isAfter(today.plusYears(MAX_YEARS_AHEAD))) {
            throw TransactionException.invalid("Choose a target date in the future.");
        }
    }

    private void audit(SavingsGoal goal, UUID actorId, String action) {
        Map<String, String> details = new LinkedHashMap<>();
        details.put("savingsGoalId", goal.id().toString());
        details.put("name", goal.name());
        details.put("targetAmount", plain(goal.targetAmount()));
        details.put("currency", goal.currency());
        details.put("targetDate", goal.targetDate().toString());
        details.put("fundingAccountId", goal.fundingAccountId().toString());
        details.put("status", goal.status().name());
        ledger.audit(goal.tenantId(), actorId, action, details);
    }

    private static String plain(BigDecimal amount) {
        return amount.stripTrailingZeros().toPlainString();
    }

    record Result(UUID goalId, boolean replayed) {
    }
}
