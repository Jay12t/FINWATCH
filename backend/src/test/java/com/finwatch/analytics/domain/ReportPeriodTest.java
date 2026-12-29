package com.finwatch.analytics.domain;

import com.finwatch.analytics.domain.ReportPeriod.Comparison;
import com.finwatch.analytics.domain.ReportPeriod.Type;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.math.BigDecimal;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

class ReportPeriodTest {
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 26);

    @ParameterizedTest
    @CsvSource({
            // type, date, from, to, end, previous from, previous to, year before from, year before to
            "DAY, 2026-12-26, 2026-12-26, 2026-12-26, 2026-12-26, 2026-12-25, 2026-12-25, 2025-12-26, 2025-12-26",
            "DAY, 2024-02-29, 2024-02-29, 2024-02-29, 2024-02-29, 2024-02-28, 2024-02-28, 2023-02-28, 2023-02-28",
            "WEEK, 2026-12-26, 2026-12-21, 2026-12-27, 2026-12-26, 2026-12-14, 2026-12-19, 2025-12-22, 2025-12-27",
            "WEEK, 2026-12-20, 2026-12-14, 2026-12-20, 2026-12-20, 2026-12-07, 2026-12-13, 2025-12-15, 2025-12-21",
            "MONTH, 2026-12-03, 2026-12-01, 2026-12-31, 2026-12-26, 2026-11-01, 2026-11-26, 2025-12-01, 2025-12-26",
            "MONTH, 2026-11-15, 2026-11-01, 2026-11-30, 2026-11-30, 2026-10-01, 2026-10-31, 2025-11-01, 2025-11-30",
            "MONTH, 2025-02-01, 2025-02-01, 2025-02-28, 2025-02-28, 2025-01-01, 2025-01-31, 2024-02-01, 2024-02-29",
            "QUARTER, 2026-12-26, 2026-10-01, 2026-12-31, 2026-12-26, 2026-07-01, 2026-09-26, 2025-10-01, 2025-12-26",
            "QUARTER, 2026-05-20, 2026-04-01, 2026-06-30, 2026-06-30, 2026-01-01, 2026-03-31, 2025-04-01, 2025-06-30",
            "YEAR, 2026-01-01, 2026-01-01, 2026-12-31, 2026-12-26, 2025-01-01, 2025-12-26, 2025-01-01, 2025-12-26",
            "YEAR, 2025-06-01, 2025-01-01, 2025-12-31, 2025-12-31, 2024-01-01, 2024-12-31, 2024-01-01, 2024-12-31",
    })
    void calendarPeriodsAreComparedLikeWithLike(
            Type type, LocalDate date, LocalDate from, LocalDate to, LocalDate end,
            LocalDate previousFrom, LocalDate previousTo, LocalDate yearFrom, LocalDate yearTo) {
        ReportPeriod period = ReportPeriod.around(type, date, TODAY);

        assertThat(period).isEqualTo(new ReportPeriod(type, from, to, end));
        assertThat(period.finished()).isEqualTo(end.equals(to));
        assertThat(period.comparison(Comparison.PREVIOUS)).isEqualTo(new DateSpan(previousFrom, previousTo));
        assertThat(period.comparison(Comparison.YEAR_BEFORE)).isEqualTo(new DateSpan(yearFrom, yearTo));
        assertThat(period.comparison(Comparison.NONE)).isNull();
    }

    @Test
    void anUnfinishedMonthNeverReachesPastAShorterOne() {
        ReportPeriod march = ReportPeriod.around(
                Type.MONTH, LocalDate.of(2026, 3, 30), LocalDate.of(2026, 3, 30));

        assertThat(march.comparison(Comparison.PREVIOUS))
                .isEqualTo(new DateSpan(LocalDate.of(2026, 2, 1), LocalDate.of(2026, 2, 28)));
    }

    @Test
    void aUserWhoseDateIsAheadOfTheServerSeesTheirOwnDay() {
        ReportPeriod period = ReportPeriod.around(Type.MONTH, TODAY.plusDays(1), TODAY);

        assertThat(period.end()).isEqualTo(TODAY.plusDays(1));
    }

    @Test
    void aChosenRangeIsComparedWithTheSameNumberOfDaysBeforeIt() {
        ReportPeriod period = ReportPeriod.custom(LocalDate.of(2026, 3, 11), LocalDate.of(2026, 3, 20));

        assertThat(period.finished()).isTrue();
        assertThat(period.comparison(Comparison.PREVIOUS))
                .isEqualTo(new DateSpan(LocalDate.of(2026, 3, 1), LocalDate.of(2026, 3, 10)));
        assertThat(period.comparison(Comparison.YEAR_BEFORE))
                .isEqualTo(new DateSpan(LocalDate.of(2025, 3, 11), LocalDate.of(2025, 3, 20)));
    }

    @ParameterizedTest
    @CsvSource(nullValues = "none", value = {
            "150, 100, 50, 50",
            "50, 100, -50, -50",
            "0, 3, -3, -100",
            "1, 3, -2, -66.7",
            "10, 0, 10, none",
            "10, -5, 15, none",
            "10, none, none, none"
    })
    void percentagesAreOnlyGivenWhereTheyMeanSomething(
            BigDecimal now, BigDecimal before, BigDecimal change, BigDecimal percent) {
        Compared compared = new Compared(now, before);

        assertThat(compared.change()).isEqualTo(change);
        if (percent == null) {
            assertThat(compared.changePercent()).isNull();
        } else {
            assertThat(compared.changePercent()).isEqualByComparingTo(percent);
        }
    }
}
