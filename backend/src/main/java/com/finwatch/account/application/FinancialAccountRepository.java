package com.finwatch.account.application;

import com.finwatch.account.domain.FinancialAccount;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface FinancialAccountRepository {
    FinancialAccount create(FinancialAccount account);

    List<FinancialAccount> findAllByTenantId(UUID tenantId, boolean includeArchived);

    Optional<FinancialAccount> findByIdAndTenantId(UUID accountId, UUID tenantId);

    /** Reads the latest committed row and locks it until the current database transaction ends. */
    Optional<FinancialAccount> findByIdAndTenantIdForUpdate(UUID accountId, UUID tenantId);

    /** Updates account details. The balance is only changed through {@link #updateBalance}. */
    Optional<FinancialAccount> update(FinancialAccount account);

    void updateBalance(FinancialAccount account);
}
