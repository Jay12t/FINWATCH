package com.finwatch.investment.application;

import java.math.BigDecimal;
import java.util.UUID;

/** {@code amountPaid} is null when the person did not say. */
public record Holding(
        UUID id, UUID tenantId, InvestmentKind kind, String symbol, String code, String name,
        BigDecimal quantity, BigDecimal amountPaid, String currency) {
}
