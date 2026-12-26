package com.finwatch.ledger.domain;

import com.finwatch.account.domain.AccountClass;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Stream;

public record LedgerAccount(
        UUID id,
        UUID tenantId,
        AccountClass accountClass,
        EntrySide normalSide,
        String currency,
        UUID financialAccountId,
        SystemAccountCode systemAccountCode,
        UUID savingsGoalId) {

    public LedgerAccount(
            UUID id,
            UUID tenantId,
            AccountClass accountClass,
            EntrySide normalSide,
            String currency,
            UUID financialAccountId,
            SystemAccountCode systemAccountCode) {
        this(id, tenantId, accountClass, normalSide, currency, financialAccountId, systemAccountCode, null);
    }

    public LedgerAccount {
        Objects.requireNonNull(id, "id is required");
        Objects.requireNonNull(tenantId, "tenantId is required");
        Objects.requireNonNull(normalSide, "normalSide is required");
        if (currency == null || !currency.matches("[A-Z0-9]{3,12}")) {
            throw new IllegalArgumentException("Currency must be 3 to 12 uppercase letters or digits");
        }
        long targets = Stream.of(financialAccountId, systemAccountCode, savingsGoalId)
                .filter(Objects::nonNull)
                .count();
        if (targets != 1) {
            throw new IllegalArgumentException(
                    "A ledger account must target exactly one financial account, system account or savings goal");
        }
        if (savingsGoalId != null && accountClass != AccountClass.ASSET) {
            throw new IllegalArgumentException("Savings goal ledger accounts are assets");
        }
        if (systemAccountCode == null) {
            Objects.requireNonNull(accountClass, "Account and savings goal ledgers require an account class");
            EntrySide expectedNormalSide = accountClass == AccountClass.ASSET
                    ? EntrySide.DEBIT
                    : EntrySide.CREDIT;
            if (normalSide != expectedNormalSide) {
                throw new IllegalArgumentException("Normal side does not match account class");
            }
        } else if (accountClass != null) {
            throw new IllegalArgumentException("System ledger accounts do not use ASSET or LIABILITY class");
        }
    }

    public BigDecimal balanceDelta(EntrySide entrySide, BigDecimal amount) {
        Objects.requireNonNull(entrySide, "entrySide is required");
        validateAmount(amount);
        return entrySide == normalSide ? amount : amount.negate();
    }

    private static void validateAmount(BigDecimal amount) {
        if (amount == null || amount.signum() <= 0) {
            throw new IllegalArgumentException("Ledger amounts must be positive");
        }
        if (amount.scale() > 8 || amount.precision() - amount.scale() > 16) {
            throw new IllegalArgumentException("Ledger amount exceeds DECIMAL(24, 8) precision");
        }
    }
}
