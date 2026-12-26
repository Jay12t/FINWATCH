package com.finwatch.activity.application;

import java.time.LocalDate;
import java.util.Map;

public interface ActivityRepository {
    long activePeople();

    long openAccounts();

    long openSavingsGoals();

    /** Posted records by the UTC day they were added. Days without any are left out. */
    Map<LocalDate, Long> recordsAddedSince(LocalDate from);
}
