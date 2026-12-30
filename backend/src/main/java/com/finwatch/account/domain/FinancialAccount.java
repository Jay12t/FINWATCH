package com.finwatch.account.domain;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Objects;
import java.util.UUID;

public record FinancialAccount(
        UUID id,
        UUID tenantId,
        String name,
        AccountType type,
        AccountClass accountClass,
        String providerName,
        String accountNumberLast4,
        String currency,
        BigDecimal currentBalance,
        AccountStatus status,
        boolean includeInTracking,
        LocalDateTime createdAt,
        LocalDateTime updatedAt) {

    public FinancialAccount {
        Objects.requireNonNull(id, "id is required");
        Objects.requireNonNull(tenantId, "tenantId is required");
        Objects.requireNonNull(type, "type is required");
        Objects.requireNonNull(accountClass, "accountClass is required");
        Objects.requireNonNull(currentBalance, "currentBalance is required");
        Objects.requireNonNull(status, "status is required");
        if (name == null || name.isBlank() || name.length() > 100) {
            throw new IllegalArgumentException("Account name must contain 1 to 100 characters");
        }
        if (providerName != null && providerName.length() > 120) {
            throw new IllegalArgumentException("Provider name must not exceed 120 characters");
        }
        if (accountNumberLast4 != null && !accountNumberLast4.matches("[0-9]{4}")) {
            throw new IllegalArgumentException("Only the last four digits of an account number may be kept");
        }
        if (currency == null || !currency.matches("[A-Z0-9]{3,12}")) {
            throw new IllegalArgumentException("Currency must be 3 to 12 uppercase letters or digits");
        }
        if (currentBalance.scale() > 8
                || currentBalance.precision() - currentBalance.scale() > 16) {
            throw new IllegalArgumentException("Balance exceeds DECIMAL(24, 8) precision");
        }
    }

    public FinancialAccount updateDetails(
            String name,
            AccountType type,
            AccountClass accountClass,
            String providerName,
            String accountNumberLast4,
            String currency) {
        if (status == AccountStatus.ARCHIVED) {
            throw new IllegalStateException("Archived accounts cannot be edited");
        }
        return new FinancialAccount(
                id, tenantId, name, type,
                accountClass == null ? this.accountClass : accountClass,
                providerName, accountNumberLast4, currency, currentBalance,
                status, includeInTracking, createdAt, updatedAt);
    }

    public FinancialAccount changeStatus(AccountStatus newStatus) {
        if (newStatus == AccountStatus.ARCHIVED) {
            throw new IllegalArgumentException("Use archive for account removal");
        }
        if (status == AccountStatus.ARCHIVED) {
            throw new IllegalStateException("Archived accounts cannot be reactivated");
        }
        return new FinancialAccount(
                id, tenantId, name, type, accountClass, providerName, accountNumberLast4, currency, currentBalance,
                newStatus, includeInTracking, createdAt, updatedAt);
    }

    public FinancialAccount changeTracking(boolean included) {
        if (status == AccountStatus.ARCHIVED) {
            throw new IllegalStateException("Archived accounts cannot change tracking");
        }
        return new FinancialAccount(
                id, tenantId, name, type, accountClass, providerName, accountNumberLast4, currency, currentBalance,
                status, included, createdAt, updatedAt);
    }

    public FinancialAccount changeBalance(BigDecimal change) {
        if (status == AccountStatus.ARCHIVED) {
            throw new IllegalStateException("Archived accounts cannot change balance");
        }
        return undoBalanceChange(change);
    }

    /** A removed account takes nothing new, but what it recorded before can still be taken back. */
    public FinancialAccount undoBalanceChange(BigDecimal change) {
        return new FinancialAccount(
                id, tenantId, name, type, accountClass, providerName, accountNumberLast4, currency, currentBalance.add(change),
                status, includeInTracking, createdAt, updatedAt);
    }

    /** Brings a removed account back in use, with the history and balance it had. */
    public FinancialAccount restore() {
        if (status != AccountStatus.ARCHIVED) {
            throw new IllegalStateException("Only removed accounts can be restored");
        }
        return new FinancialAccount(
                id, tenantId, name, type, accountClass, providerName, accountNumberLast4, currency, currentBalance,
                AccountStatus.ACTIVE, true, createdAt, updatedAt);
    }

    /**
     * Takes the account out of every list and balance total. Its balance and history are kept, and so is the
     * tracking choice, which decides whether its past income and expenses still count.
     */
    public FinancialAccount archive() {
        if (status == AccountStatus.ARCHIVED) {
            return this;
        }
        return new FinancialAccount(
                id, tenantId, name, type, accountClass, providerName, accountNumberLast4, currency, currentBalance,
                AccountStatus.ARCHIVED, includeInTracking, createdAt, updatedAt);
    }
}
