package com.finwatch.savings.application;

import com.finwatch.savings.domain.SavingsGoal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Every read and write is limited to one tenant. Money figures come from posted ledger entries. */
public interface SavingsGoalRepository {
    void create(SavingsGoal goal, String idempotencyKey, byte[] requestHash);

    Optional<StoredRequest> findByIdempotencyKey(UUID tenantId, String idempotencyKey);

    /** Locks the goal until the current database transaction ends. Returns false if it is not owned. */
    boolean lock(UUID tenantId, UUID goalId);

    Optional<FundedGoal> find(UUID tenantId, UUID goalId);

    /** Counts money moved on or before {@code asOf}, or all of it when that is null. */
    List<FundedGoal> findAll(UUID tenantId, LocalDate asOf);

    void update(SavingsGoal goal);

    List<Movement> findMovements(UUID tenantId, UUID goalId, int limit, long offset);

    long countMovements(UUID tenantId, UUID goalId);

    record StoredRequest(UUID goalId, byte[] requestHash) {
    }

    record FundedGoal(
            SavingsGoal goal, String fundingAccountName, BigDecimal contributed, BigDecimal withdrawn) {
        BigDecimal saved() {
            return contributed.subtract(withdrawn);
        }
    }

    record Movement(
            UUID transactionId,
            Kind kind,
            BigDecimal amount,
            String currency,
            UUID accountId,
            String accountName,
            LocalDate occurredOn,
            LocalDateTime postedAt) {
        public enum Kind {
            CONTRIBUTION,
            WITHDRAWAL
        }
    }
}
