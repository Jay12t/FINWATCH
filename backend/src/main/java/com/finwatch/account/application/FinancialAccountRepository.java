package com.finwatch.account.application;

import com.finwatch.account.domain.FinancialAccount;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface FinancialAccountRepository {
    FinancialAccount create(FinancialAccount account);

    List<FinancialAccount> findAllByTenantId(UUID tenantId, boolean includeArchived);

    Optional<FinancialAccount> findByIdAndTenantId(UUID accountId, UUID tenantId);

    Optional<FinancialAccount> update(FinancialAccount account);
}
