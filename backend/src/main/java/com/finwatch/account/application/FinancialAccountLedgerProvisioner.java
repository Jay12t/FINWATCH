package com.finwatch.account.application;

import com.finwatch.account.domain.FinancialAccount;

import java.util.UUID;

public interface FinancialAccountLedgerProvisioner {
    void provisionOpeningBalance(FinancialAccount account, UUID actorId);

    boolean hasPostedEntries(UUID tenantId, UUID financialAccountId);
}
