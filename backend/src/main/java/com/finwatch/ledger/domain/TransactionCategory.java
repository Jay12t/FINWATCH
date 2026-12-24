package com.finwatch.ledger.domain;

import java.util.Objects;
import java.util.UUID;

public record TransactionCategory(
        UUID id,
        UUID tenantId,
        String name,
        Kind kind,
        Status status) {

    public TransactionCategory {
        Objects.requireNonNull(id, "id is required");
        Objects.requireNonNull(tenantId, "tenantId is required");
        Objects.requireNonNull(kind, "kind is required");
        Objects.requireNonNull(status, "status is required");
        if (name == null || name.isBlank() || name.length() > 100) {
            throw new IllegalArgumentException("Category name must contain 1 to 100 characters");
        }
    }

    public enum Kind {
        INCOME,
        EXPENSE
    }

    public enum Status {
        ACTIVE,
        ARCHIVED
    }
}
