package com.finwatch.investment.application;

import java.math.BigDecimal;
import java.math.MathContext;
import java.time.Instant;
import java.util.Map;

/** One investment's latest price, in every currency its source gives. {@code changePercent} may be null. */
public record Quote(
        InvestmentKind kind, String symbol, String code, String name, BigDecimal price, String currency,
        Map<String, BigDecimal> rates, BigDecimal changePercent, Instant asOf) {

    /** Null when the source has no rate for that currency. */
    public BigDecimal priceIn(String wanted) {
        BigDecimal rate = rates.get(wanted);
        return rate == null ? null : price.multiply(rate, MathContext.DECIMAL64);
    }
}
