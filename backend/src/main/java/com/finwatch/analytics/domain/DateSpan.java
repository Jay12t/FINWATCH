package com.finwatch.analytics.domain;

import java.time.LocalDate;

/** Both days are included. */
public record DateSpan(LocalDate from, LocalDate to) {
    public DateSpan {
        if (from.isAfter(to)) {
            throw new IllegalArgumentException("The first day must not be after the last day");
        }
    }
}
