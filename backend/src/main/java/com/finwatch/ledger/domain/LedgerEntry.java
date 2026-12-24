package com.finwatch.ledger.domain;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.UUID;

public record LedgerEntry(
        UUID ledgerAccountId,
        EntrySide side,
        BigDecimal amount,
        String currency) {

    public LedgerEntry {
        Objects.requireNonNull(ledgerAccountId, "ledgerAccountId is required");
        Objects.requireNonNull(side, "side is required");
        if (amount == null || amount.signum() <= 0) {
            throw new IllegalArgumentException("Ledger amounts must be positive");
        }
        if (amount.scale() > 8 || amount.precision() - amount.scale() > 16) {
            throw new IllegalArgumentException("Ledger amount exceeds DECIMAL(24, 8) precision");
        }
        if (currency == null || !currency.matches("[A-Z0-9]{3,12}")) {
            throw new IllegalArgumentException("Currency must be 3 to 12 uppercase letters or digits");
        }
    }
}
