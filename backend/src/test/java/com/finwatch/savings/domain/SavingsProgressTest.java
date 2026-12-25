package com.finwatch.savings.domain;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SavingsProgressTest {
    private static final LocalDate TODAY = LocalDate.of(2026, 1, 31);
    private static final LocalDateTime NOW = TODAY.atStartOfDay();

    @Test
    void figuresComeFromContributionsLessWithdrawals() {
        SavingsProgress progress = progress(goal("300", "GHS", TODAY.plusMonths(3), SavingsGoalStatus.ACTIVE), "150", "50");

        assertThat(progress.saved()).isEqualByComparingTo("100");
        assertThat(progress.remaining()).isEqualByComparingTo("200");
        assertThat(progress.percentComplete()).isEqualByComparingTo("33.33");
        assertThat(progress.daysRemaining()).isEqualTo(89);
        assertThat(progress.suggestedMonthlyContribution()).isEqualByComparingTo("66.67");
    }

    @Test
    void percentageNeverRoundsUpToOneHundred() {
        assertThat(progress(goal("100000", "GHS", TODAY.plusDays(1), SavingsGoalStatus.ACTIVE), "99999.99", "0")
                .percentComplete()).isEqualByComparingTo("99.99");
    }

    @ParameterizedTest
    @CsvSource({
            "2026-02-01, 100",   // one day left is one payment
            "2026-02-28, 100",   // exactly one month
            "2026-03-01, 50",    // just over one month is two payments
            "2027-01-31, 8.34"   // twelve payments, rounded up
    })
    void monthlySuggestionSplitsTheRemainderOverThePaymentsLeft(LocalDate targetDate, String expected) {
        assertThat(progress(goal("100", "GHS", targetDate, SavingsGoalStatus.ACTIVE), "0", "0")
                .suggestedMonthlyContribution()).isEqualByComparingTo(expected);
    }

    @Test
    void monthlySuggestionUsesThePrecisionOfTheCurrency() {
        LocalDate target = TODAY.plusMonths(3);
        assertThat(progress(goal("100", "JPY", target, SavingsGoalStatus.ACTIVE), "0", "0")
                .suggestedMonthlyContribution()).isEqualByComparingTo("34");
        assertThat(progress(goal("0.001", "BTC", target, SavingsGoalStatus.ACTIVE), "0", "0")
                .suggestedMonthlyContribution()).isEqualByComparingTo("0.00033334");
    }

    @Test
    void nothingIsSuggestedWhenOverdueReachedOrCompleted() {
        SavingsProgress overdue = progress(goal("100", "GHS", TODAY.minusDays(3), SavingsGoalStatus.ACTIVE), "0", "0");
        SavingsProgress exceeded = progress(goal("100", "GHS", TODAY.plusDays(9), SavingsGoalStatus.ACTIVE), "120", "0");
        SavingsProgress spent = progress(goal("100", "GHS", TODAY.plusDays(9), SavingsGoalStatus.COMPLETED), "100", "100");

        assertThat(overdue.daysRemaining()).isZero();
        assertThat(overdue.suggestedMonthlyContribution()).isNull();
        assertThat(exceeded.remaining()).isZero();
        assertThat(exceeded.percentComplete()).isEqualByComparingTo("100");
        assertThat(exceeded.suggestedMonthlyContribution()).isNull();
        assertThat(spent.saved()).isZero();
        assertThat(spent.percentComplete()).isEqualByComparingTo("100");
    }

    @Test
    void statusChangesFollowTheRules() {
        SavingsGoal active = goal("100", "GHS", TODAY.plusDays(9), SavingsGoalStatus.ACTIVE);
        BigDecimal target = new BigDecimal("100");

        SavingsGoal paused = active.changeStatus(SavingsGoalStatus.PAUSED, BigDecimal.TEN, NOW);
        assertThat(paused.acceptsContributions()).isFalse();
        assertThat(paused.changeStatus(SavingsGoalStatus.ACTIVE, BigDecimal.TEN, NOW)).isEqualTo(active);
        SavingsGoal completed = active.changeStatus(SavingsGoalStatus.COMPLETED, target, NOW);
        assertThat(completed.completedAt()).isEqualTo(NOW);
        assertThat(completed.changeStatus(SavingsGoalStatus.ACTIVE, target, NOW).completedAt()).isNull();
        SavingsGoal cancelled = active.changeStatus(SavingsGoalStatus.CANCELLED, BigDecimal.ZERO, NOW);

        assertRefused(active, SavingsGoalStatus.COMPLETED, "99.99999999");
        assertRefused(active, SavingsGoalStatus.CANCELLED, "0.00000001");
        assertRefused(completed, SavingsGoalStatus.PAUSED, "100");
        assertRefused(completed, SavingsGoalStatus.CANCELLED, "0");
        assertRefused(cancelled, SavingsGoalStatus.ACTIVE, "0");
        assertThatThrownBy(() -> completed.updateDetails("New", null, target, TODAY, active.fundingAccountId()))
                .isInstanceOf(IllegalStateException.class);
    }

    private static void assertRefused(SavingsGoal goal, SavingsGoalStatus status, String saved) {
        assertThatThrownBy(() -> goal.changeStatus(status, new BigDecimal(saved), NOW))
                .isInstanceOf(IllegalStateException.class);
    }

    private static SavingsProgress progress(SavingsGoal goal, String contributed, String withdrawn) {
        return SavingsProgress.of(goal, new BigDecimal(contributed), new BigDecimal(withdrawn), TODAY);
    }

    private static SavingsGoal goal(String target, String currency, LocalDate date, SavingsGoalStatus status) {
        return new SavingsGoal(UUID.randomUUID(), UUID.randomUUID(), "Goal", null, new BigDecimal(target), currency,
                date, UUID.randomUUID(), status, status == SavingsGoalStatus.COMPLETED ? NOW : null, NOW, NOW);
    }
}
