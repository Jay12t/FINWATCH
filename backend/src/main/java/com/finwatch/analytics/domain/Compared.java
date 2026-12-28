package com.finwatch.analytics.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * An amount next to the same amount in an earlier period.
 *
 * @param before null when there is nothing to compare with
 */
public record Compared(BigDecimal now, BigDecimal before) {
    private static final BigDecimal ONE_HUNDRED = BigDecimal.valueOf(100);

    public BigDecimal change() {
        return before == null ? null : now.subtract(before);
    }

    /** (now − before) ÷ before. Null when the earlier amount is not above zero, where a percentage means nothing. */
    public BigDecimal changePercent() {
        return before == null || before.signum() <= 0 ? null : percent(change(), before);
    }

    /** {@code part} as a percentage of {@code whole}, to one decimal. Null when the whole is not above zero. */
    public static BigDecimal percent(BigDecimal part, BigDecimal whole) {
        return whole.signum() <= 0 ? null
                : part.multiply(ONE_HUNDRED).divide(whole, 1, RoundingMode.HALF_UP);
    }
}
