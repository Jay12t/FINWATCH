package com.finwatch.analytics.domain;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.IsoFields;
import java.time.temporal.TemporalAdjusters;

/**
 * A calendar period or a chosen range of days.
 *
 * @param to the last day of the whole period, which can still be ahead
 * @param end the last day that has come so far, so before {@code to} while the period is unfinished
 */
public record ReportPeriod(Type type, LocalDate from, LocalDate to, LocalDate end) {
    public enum Type {
        DAY,
        WEEK,
        MONTH,
        QUARTER,
        YEAR,
        CUSTOM
    }

    public enum Comparison {
        PREVIOUS,
        YEAR_BEFORE,
        NONE
    }

    /** The calendar period around {@code date}. Weeks start on Monday. */
    public static ReportPeriod around(Type type, LocalDate date, LocalDate today) {
        LocalDate from = switch (type) {
            case DAY -> date;
            case WEEK -> date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
            case MONTH -> date.withDayOfMonth(1);
            case QUARTER -> date.with(IsoFields.DAY_OF_QUARTER, 1);
            case YEAR -> date.withDayOfYear(1);
            case CUSTOM -> throw new IllegalArgumentException("A chosen range needs both its days");
        };
        LocalDate to = lastDay(type, from);
        // A user's date can be one ahead of the server's.
        LocalDate reached = date.isAfter(today) ? date : today;
        return new ReportPeriod(type, from, to, to.isAfter(reached) ? reached : to);
    }

    public static ReportPeriod custom(LocalDate from, LocalDate to) {
        return new ReportPeriod(Type.CUSTOM, from, to, to);
    }

    public boolean finished() {
        return end.equals(to);
    }

    /**
     * The days to compare with, or null for none. An unfinished period is compared with the same part of the
     * earlier one, so 1–26 December goes with 1–26 November.
     */
    public DateSpan comparison(Comparison comparison) {
        return switch (comparison) {
            case NONE -> null;
            case PREVIOUS -> previous();
            case YEAR_BEFORE -> yearBefore();
        };
    }

    private DateSpan previous() {
        if (type == Type.CUSTOM) {
            long days = to.toEpochDay() - from.toEpochDay() + 1;
            return new DateSpan(from.minusDays(days), from.minusDays(1));
        }
        return finished()
                ? new DateSpan(back(from), from.minusDays(1))
                : new DateSpan(back(from), back(end));
    }

    private LocalDate back(LocalDate day) {
        return switch (type) {
            case DAY -> day.minusDays(1);
            case WEEK -> day.minusWeeks(1);
            case MONTH -> day.minusMonths(1);
            case QUARTER -> day.minusMonths(3);
            case YEAR -> day.minusYears(1);
            case CUSTOM -> throw new IllegalStateException("A chosen range moves by its own length");
        };
    }

    private DateSpan yearBefore() {
        if (type == Type.WEEK) {
            // 52 whole weeks, so that weekdays are compared with the same weekdays.
            return new DateSpan(from.minusWeeks(52), end.minusWeeks(52));
        }
        LocalDate start = from.minusYears(1);
        return new DateSpan(start, finished() && type != Type.CUSTOM ? lastDay(type, start) : end.minusYears(1));
    }

    private static LocalDate lastDay(Type type, LocalDate from) {
        return switch (type) {
            case DAY, CUSTOM -> from;
            case WEEK -> from.plusDays(6);
            case MONTH -> from.plusMonths(1).minusDays(1);
            case QUARTER -> from.plusMonths(3).minusDays(1);
            case YEAR -> from.plusYears(1).minusDays(1);
        };
    }
}
