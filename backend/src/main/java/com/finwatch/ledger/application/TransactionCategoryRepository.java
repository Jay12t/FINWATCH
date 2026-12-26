package com.finwatch.ledger.application;

import com.finwatch.ledger.domain.TransactionCategory;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface TransactionCategoryRepository {
    List<TransactionCategory> findActive(UUID tenantId);

    Optional<TransactionCategory> findById(UUID tenantId, UUID categoryId);

    Optional<TransactionCategory> findByKindAndName(UUID tenantId, TransactionCategory.Kind kind, String name);

    void create(TransactionCategory category);

    void changeStatus(UUID tenantId, UUID categoryId, TransactionCategory.Status status);
}
