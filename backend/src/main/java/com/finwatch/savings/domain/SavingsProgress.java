package com.finwatch.savings.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Currency;

/**
 * Figures derived from a goal and its recorded movements.
 *
 * @param percentComplete rounded down, so 100 always means the target was reached
 * @param suggestedMonthlyContribution null when nothing more is needed or the target date has passed
 */
public record SavingsProgress(
        BigDecimal contributed,
        BigDecimal withdrawn,
        BigDecimal saved,
        BigDecimal remaining,
        BigDecimal percentComplete,
        long daysRemaining,
        BigDecimal suggestedMonthlyContribution) {
    private static final BigDecimal ONE_HUNDRED = BigDecimal.valueOf(100);
    private static final int MAX_MONEY_SCALE = 8;

    public static SavingsProgress of(
            SavingsGoal goal, BigDecimal contributed, BigDecimal withdrawn, LocalDate today) {
        BigDecimal saved = contributed.subtract(withdrawn);
        // A completed goal stays complete when its money is later withdrawn and spent.
        boolean completed = goal.status() == SavingsGoalStatus.COMPLETED;
        BigDecimal remaining = completed
                ? BigDecimal.ZERO
                : goal.targetAmount().subtract(saved).max(BigDecimal.ZERO);
        BigDecimal percent = remaining.signum() == 0
                ? ONE_HUNDRED
                : saved.multiply(ONE_HUNDRED).divide(goal.targetAmount(), 2, RoundingMode.DOWN);
        long daysRemaining = Math.max(0, ChronoUnit.DAYS.between(today, goal.targetDate()));
        return new SavingsProgress(contributed, withdrawn, saved, remaining, percent, daysRemaining,
                suggestedMonthly(goal, remaining, today));
    }

    /** Splits the remainder over the monthly payments left, rounded up so the target is not missed. */
    private static BigDecimal suggestedMonthly(SavingsGoal goal, BigDecimal remaining, LocalDate today) {
        if (remaining.signum() == 0
                || goal.status() == SavingsGoalStatus.CANCELLED
                || !goal.targetDate().isAfter(today)) {
            return null;
        }
        long months = ChronoUnit.MONTHS.between(today, goal.targetDate());
        if (today.plusMonths(months).isBefore(goal.targetDate())) {
            months++;
        }
        return remaining.divide(BigDecimal.valueOf(months), moneyScale(goal.currency()), RoundingMode.CEILING);
    }

    private static int moneyScale(String currency) {
        try {
            int digits = Currency.getInstance(currency).getDefaultFractionDigits();
            return digits < 0 ? MAX_MONEY_SCALE : digits;
        } catch (IllegalArgumentException notAnIsoCurrency) {
            return MAX_MONEY_SCALE;
        }
    }
}
