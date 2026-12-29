package com.finwatch.connection.domain;

import com.finwatch.account.domain.AccountType;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * An account the institution reported.
 *
 * @param chosen the person wants FINWATCH to track it
 * @param financialAccountId the FINWATCH account that follows it, or null before the first update
 * @param syncedThrough the last day whose transactions were read, or null
 * @param sealedPosition where the provider said to continue, or null
 */
public record LinkedAccount(
        UUID id,
        String sealedProviderId,
        String name,
        AccountType type,
        String accountNumberLast4,
        String currency,
        boolean chosen,
        UUID financialAccountId,
        BigDecimal reportedBalance,
        BigDecimal availableBalance,
        Instant balanceAsOf,
        LocalDate syncedThrough,
        String sealedPosition) {
}
