package com.finwatch.dashboard.application;

import com.finwatch.dashboard.application.DashboardRepository.DailyFlow;
import com.finwatch.dashboard.application.FlowSeries.Point;
import com.finwatch.dashboard.application.FlowSeries.Step;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class FlowSeriesTest {
    @ParameterizedTest
    @CsvSource({
            "2026-03-01, 2026-03-01, DAY, 1",
            "2026-03-01, 2026-03-31, DAY, 31",
            "2026-03-01, 2026-04-01, WEEK, 5",
            "2026-01-01, 2026-03-31, WEEK, 13",
            "2026-01-01, 2026-07-02, WEEK, 27",
            "2026-01-01, 2026-07-03, MONTH, 7",
            "2024-01-15, 2026-01-14, MONTH, 25"
    })
    void stepSizeKeepsTheChartReadable(LocalDate from, LocalDate to, Step step, int points) {
        FlowSeries series = FlowSeries.of(from, to, List.of());

        assertThat(series.step()).isEqualTo(step);
        assertThat(series.points()).hasSize(points);
        assertThat(series.points().get(0).from()).isEqualTo(from);
        assertThat(series.points().get(points - 1).to()).isEqualTo(to);
        for (int index = 1; index < points; index++) {
            assertThat(series.points().get(index).from())
                    .isEqualTo(series.points().get(index - 1).to().plusDays(1));
        }
    }

    @Test
    void everyFlowLandsInItsStepOnce() {
        LocalDate from = LocalDate.of(2026, 1, 15);
        LocalDate to = LocalDate.of(2026, 8, 10);
        FlowSeries series = FlowSeries.of(from, to, List.of(
                flow(from, "10", "1"), flow(LocalDate.of(2026, 1, 31), "0.00000001", "0"),
                flow(LocalDate.of(2026, 2, 1), "0", "5"), flow(to, "7", "0")));

        List<Point> points = series.points();
        assertThat(points.get(0).income()).isEqualByComparingTo("10.00000001");
        assertThat(points.get(0).expenses()).isEqualByComparingTo("1");
        assertThat(points.get(1).expenses()).isEqualByComparingTo("5");
        assertThat(points.get(2).income()).isZero();
        assertThat(points.get(7).income()).isEqualByComparingTo("7");
    }

    private static DailyFlow flow(LocalDate day, String income, String expenses) {
        return new DailyFlow("GHS", day, new BigDecimal(income), new BigDecimal(expenses));
    }
}
