package com.finwatch.activity.application;

import java.time.LocalDate;
import java.util.List;

/** Counts across everyone. It must never hold a name, an amount or anything about one person. */
public record PlatformActivity(long people, long accounts, long savingsGoals, List<DayCount> records) {

    /** How many records were added on a day, in UTC. */
    public record DayCount(LocalDate date, long count) {
    }
}
