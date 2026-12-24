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
            String currency) {
        if (status == AccountStatus.ARCHIVED) {
            throw new IllegalStateException("Archived accounts cannot be edited");
        }
        return new FinancialAccount(
                id, tenantId, name, type,
                accountClass == null ? this.accountClass : accountClass,
                providerName, currency, currentBalance,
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
                id, tenantId, name, type, accountClass, providerName, currency, currentBalance,
                newStatus, includeInTracking, createdAt, updatedAt);
    }

    public FinancialAccount changeTracking(boolean included) {
        if (status == AccountStatus.ARCHIVED) {
            throw new IllegalStateException("Archived accounts cannot change tracking");
        }
        return new FinancialAccount(
                id, tenantId, name, type, accountClass, providerName, currency, currentBalance,
                status, included, createdAt, updatedAt);
    }

    public FinancialAccount archive() {
        if (status == AccountStatus.ARCHIVED) {
            return this;
        }
        if (currentBalance.signum() != 0) {
            throw new IllegalStateException("Only zero-balance accounts can be archived");
        }
        return new FinancialAccount(
                id, tenantId, name, type, accountClass, providerName, currency, currentBalance,
                AccountStatus.ARCHIVED, false, createdAt, updatedAt);
    }
}
