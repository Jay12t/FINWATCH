package com.finwatch.providers.contract;

import com.finwatch.account.domain.AccountType;
import com.finwatch.providers.application.FinancialDataProvider;

class WindowBankContractTest extends FinancialDataProviderContract {
    private final WindowBank bank = new WindowBank();

    @Override
    FinancialDataProvider filled() {
        bank.account("A1", AccountType.BANK, "0123456789", "120.50")
                .line("L1", "-20.50", TODAY.minusDays(3), "Shop", "R1")
                .line("L2", "100", TODAY.minusDays(1), "Salary", null)
                .pending("L3", "-5", TODAY, "Bus");
        return bank;
    }

    @Override
    void changeLines() {
        bank.accounts.get("A1").line("L1", "-21.50", TODAY.minusDays(3), "Shop", "R1").withdraw("L2");
    }
}
