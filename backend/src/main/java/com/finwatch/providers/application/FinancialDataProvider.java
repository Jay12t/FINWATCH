package com.finwatch.providers.application;

import com.finwatch.consent.application.AuthorizedAccess;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/** Reads financial data. There is deliberately no way to move money. */
public interface FinancialDataProvider extends IntegrationProvider {
    List<ProviderAccount> accounts(AuthorizedAccess access);

    ProviderBalance balance(AuthorizedAccess access, String providerAccountId);

    /** {@code cursor} is null for the first page. */
    TransactionPage transactions(AuthorizedAccess access, String providerAccountId, String cursor);

    record ProviderAccount(String providerAccountId, String name, String currency, String lastFourDigits) {
    }

    record ProviderBalance(BigDecimal amount, String currency, Instant asOf) {
    }

    /** Money out is negative. */
    record ProviderTransaction(
            String providerTransactionId, BigDecimal amount, String currency, LocalDate occurredOn, String description) {
    }

    /** {@code nextCursor} is null on the last page. */
    record TransactionPage(List<ProviderTransaction> transactions, String nextCursor) {
    }
}
