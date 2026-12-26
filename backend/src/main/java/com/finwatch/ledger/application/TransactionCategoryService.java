package com.finwatch.ledger.application;

import com.finwatch.ledger.domain.TransactionCategory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
@Transactional
public class TransactionCategoryService {
    private final TransactionCategoryRepository repository;

    public TransactionCategoryService(TransactionCategoryRepository repository) {
        this.repository = repository;
    }

    @Transactional(readOnly = true)
    public List<TransactionCategory> list(UUID tenantId) {
        return repository.findActive(tenantId);
    }

    /** Creates a category, or restores a removed one with the same name. */
    public TransactionCategory create(UUID tenantId, TransactionCategory.Kind kind, String suppliedName) {
        String name = suppliedName.trim();
        Optional<TransactionCategory> existing = repository.findByKindAndName(tenantId, kind, name);
        if (existing.isPresent()) {
            TransactionCategory category = existing.get();
            if (category.status() == TransactionCategory.Status.ACTIVE) {
                throw alreadyExists();
            }
            repository.changeStatus(tenantId, category.id(), TransactionCategory.Status.ACTIVE);
            return new TransactionCategory(
                    category.id(), tenantId, category.name(), kind, TransactionCategory.Status.ACTIVE);
        }
        TransactionCategory category = new TransactionCategory(
                UUID.randomUUID(), tenantId, name, kind, TransactionCategory.Status.ACTIVE);
        try {
            repository.create(category);
        } catch (DuplicateKeyException exception) {
            throw alreadyExists();
        }
        return category;
    }

    /** Hides the category from new transactions. Past transactions keep it. */
    public void archive(UUID tenantId, UUID categoryId) {
        repository.findById(tenantId, categoryId)
                .orElseThrow(() -> TransactionException.notFound("Category not found."));
        repository.changeStatus(tenantId, categoryId, TransactionCategory.Status.ARCHIVED);
    }

    private static TransactionException alreadyExists() {
        return TransactionException.conflict("You already have a category with this name.");
    }
}
