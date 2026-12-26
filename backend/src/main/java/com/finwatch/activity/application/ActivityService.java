package com.finwatch.activity.application;

import com.finwatch.activity.application.PlatformActivity.DayCount;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

/** The figures are public, so they are kept for a while: visitors cannot make the database recount. */
@Service
public class ActivityService {
    private static final int DAYS = 7;

    private final ActivityRepository repository;
    private final Duration keepFor;
    private PlatformActivity latest;
    private Instant expiresAt = Instant.MIN;

    ActivityService(ActivityRepository repository, @Value("${finwatch.activity.keep-for:PT5M}") Duration keepFor) {
        this.repository = repository;
        this.keepFor = keepFor;
    }

    public synchronized PlatformActivity current() {
        Instant now = Instant.now();
        if (!now.isBefore(expiresAt)) {
            latest = count();
            expiresAt = now.plus(keepFor);
        }
        return latest;
    }

    private PlatformActivity count() {
        LocalDate from = LocalDate.now(ZoneOffset.UTC).minusDays(DAYS - 1);
        Map<LocalDate, Long> added = repository.recordsAddedSince(from);
        List<DayCount> records = IntStream.range(0, DAYS)
                .mapToObj(from::plusDays)
                .map(day -> new DayCount(day, added.getOrDefault(day, 0L)))
                .toList();
        return new PlatformActivity(
                repository.activePeople(), repository.openAccounts(), repository.openSavingsGoals(), records);
    }
}
