package com.finwatch.savings.domain;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Objects;
import java.util.UUID;

/** A target to save towards. The money itself is held in the goal's ledger account. */
public record SavingsGoal(
        UUID id,
        UUID tenantId,
        String name,
        String description,
        BigDecimal targetAmount,
        String currency,
        LocalDate targetDate,
        UUID fundingAccountId,
        SavingsGoalStatus status,
        LocalDateTime completedAt,
        LocalDateTime createdAt,
        LocalDateTime updatedAt) {

    public SavingsGoal {
        Objects.requireNonNull(id, "id is required");
        Objects.requireNonNull(tenantId, "tenantId is required");
        Objects.requireNonNull(currency, "currency is required");
        Objects.requireNonNull(targetDate, "targetDate is required");
        Objects.requireNonNull(fundingAccountId, "fundingAccountId is required");
        Objects.requireNonNull(status, "status is required");
        if (name == null || name.isBlank() || name.length() > 100) {
            throw new IllegalArgumentException("Goal name must contain 1 to 100 characters");
        }
        if (description != null && description.length() > 500) {
            throw new IllegalArgumentException("Description must not exceed 500 characters");
        }
        if (targetAmount == null || targetAmount.signum() <= 0) {
            throw new IllegalArgumentException("Target amount must be greater than zero");
        }
        if ((status == SavingsGoalStatus.COMPLETED) != (completedAt != null)) {
            throw new IllegalArgumentException("Only completed goals have a completion time");
        }
    }

    public SavingsGoal updateDetails(
            String name, String description, BigDecimal targetAmount, LocalDate targetDate, UUID fundingAccountId) {
        if (status != SavingsGoalStatus.ACTIVE && status != SavingsGoalStatus.PAUSED) {
            throw new IllegalStateException("Only active or paused goals can be edited.");
        }
        return new SavingsGoal(id, tenantId, name, description, targetAmount, currency, targetDate,
                fundingAccountId, status, completedAt, createdAt, updatedAt);
    }

    /** Moves the goal to another status. {@code saved} is what its ledger account holds now. */
    public SavingsGoal changeStatus(SavingsGoalStatus next, BigDecimal saved, LocalDateTime now) {
        if (next == status) {
            return this;
        }
        if (status == SavingsGoalStatus.CANCELLED) {
            throw new IllegalStateException("A cancelled goal cannot be changed.");
        }
        switch (next) {
            case ACTIVE -> { }
            case PAUSED -> {
                if (status != SavingsGoalStatus.ACTIVE) {
                    throw new IllegalStateException("Only an active goal can be paused.");
                }
            }
            case COMPLETED -> {
                if (saved.compareTo(targetAmount) < 0) {
                    throw new IllegalStateException("Reach the target amount before completing this goal.");
                }
            }
            case CANCELLED -> {
                if (saved.signum() != 0) {
                    throw new IllegalStateException(
                            "Withdraw the money saved in this goal before cancelling it.");
                }
                if (status == SavingsGoalStatus.COMPLETED) {
                    throw new IllegalStateException("A completed goal cannot be cancelled.");
                }
            }
        }
        return new SavingsGoal(id, tenantId, name, description, targetAmount, currency, targetDate,
                fundingAccountId, next, next == SavingsGoalStatus.COMPLETED ? now : null, createdAt, updatedAt);
    }

    public boolean acceptsContributions() {
        return status == SavingsGoalStatus.ACTIVE;
    }
}
