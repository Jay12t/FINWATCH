package com.finwatch.dashboard.application;

import com.finwatch.dashboard.application.DashboardRepository.DailyFlow;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

/** Groups daily flows into evenly labelled steps, keeping steps without activity as zero. */
public record FlowSeries(Step step, List<Point> points) {
    private static final int MAX_DAILY_POINTS = 31;
    private static final int MAX_WEEKLY_DAYS = 183;

    public enum Step {
        DAY,
        WEEK,
        MONTH
    }

    public record Point(LocalDate from, LocalDate to, BigDecimal income, BigDecimal expenses) {
    }

    static Step stepFor(LocalDate from, LocalDate to) {
        long days = ChronoUnit.DAYS.between(from, to) + 1;
        return days <= MAX_DAILY_POINTS ? Step.DAY : days <= MAX_WEEKLY_DAYS ? Step.WEEK : Step.MONTH;
    }

    /** {@code flows} must be in date order and within the range. */
    static FlowSeries of(LocalDate from, LocalDate to, List<DailyFlow> flows) {
        Step step = stepFor(from, to);
        List<Point> points = new ArrayList<>();
        int next = 0;
        for (LocalDate start = from; !start.isAfter(to); ) {
            LocalDate following = switch (step) {
                case DAY -> start.plusDays(1);
                case WEEK -> start.plusWeeks(1);
                case MONTH -> start.withDayOfMonth(1).plusMonths(1);
            };
            BigDecimal income = BigDecimal.ZERO;
            BigDecimal expenses = BigDecimal.ZERO;
            while (next < flows.size() && flows.get(next).day().isBefore(following)) {
                income = income.add(flows.get(next).income());
                expenses = expenses.add(flows.get(next).expenses());
                next++;
            }
            LocalDate end = following.minusDays(1);
            points.add(new Point(start, end.isAfter(to) ? to : end, income, expenses));
            start = following;
        }
        return new FlowSeries(step, points);
    }
}
