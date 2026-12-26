package com.finwatch.identity.application;

import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AttemptLimiterTest {
    private final MovableClock clock = new MovableClock();
    private final AttemptLimiter limiter = new AttemptLimiter(4, clock);

    @Test
    void theLimitEndsAfterFifteenMinutes() {
        for (int attempt = 0; attempt < 5; attempt++) {
            limiter.beforeSignIn("ama@example.test", "a");
        }
        refused(() -> limiter.beforeSignIn("AMA@example.test ", "a"));
        clock.move(Duration.ofMinutes(14));
        refused(() -> limiter.beforeSignIn("ama@example.test", "a"));
        clock.move(Duration.ofMinutes(1));
        allowed(() -> limiter.beforeSignIn("ama@example.test", "a"));
    }

    @Test
    void correctPasswordsNeverUseUpTheLimit() {
        for (int signIn = 0; signIn < 200; signIn++) {
            limiter.beforeSignIn("ama@example.test", "a");
            limiter.signedIn("ama@example.test", "a");
        }
        allowed(() -> limiter.beforeSignIn("ama@example.test", "a"));
    }

    @Test
    void guessingSpreadAcrossPeopleOrAddressesIsAlsoLimited() {
        for (int guess = 0; guess < 50; guess++) {
            limiter.beforeSignIn("person" + guess + "@example.test", "one-address");
            limiter.beforeSignIn("ama@example.test", "address" + guess);
        }
        refused(() -> limiter.beforeSignIn("someone-new@example.test", "one-address"));
        refused(() -> limiter.beforeSignIn("ama@example.test", "address-new"));
    }

    @Test
    void simultaneousGuessesCannotSlipThrough() throws Exception {
        AtomicInteger allowed = new AtomicInteger();
        try (var workers = Executors.newFixedThreadPool(16)) {
            for (int guess = 0; guess < 200; guess++) {
                workers.submit(() -> {
                    limiter.beforeSignIn("ama@example.test", "a");
                    allowed.incrementAndGet();
                });
            }
        }
        assertThat(allowed).hasValue(5);
    }

    @Test
    void emailsAreLimitedForEachAddressAndRecoveriesForEachPerson() {
        for (int request = 0; request < 3; request++) {
            limiter.beforeRecovery("ama@example.test", "address" + request);
        }
        refused(() -> limiter.beforeRecovery("ama@example.test", "address-new"));

        for (int request = 0; request < 4; request++) {
            limiter.beforeEmail("busy");
        }
        refused(() -> limiter.beforeEmail("busy"));
        clock.move(Duration.ofHours(1));
        allowed(() -> limiter.beforeRecovery("ama@example.test", "busy"));
    }

    private static void refused(org.assertj.core.api.ThrowableAssert.ThrowingCallable action) {
        assertThatThrownBy(action).isInstanceOfSatisfying(ResponseStatusException.class,
                exception -> assertThat(exception.getStatusCode().value()).isEqualTo(429));
    }

    private static void allowed(org.assertj.core.api.ThrowableAssert.ThrowingCallable action) {
        assertThatCode(action).doesNotThrowAnyException();
    }

    private static final class MovableClock extends Clock {
        private Instant now = Instant.parse("2026-01-01T00:00:00Z");

        void move(Duration duration) {
            now = now.plus(duration);
        }

        @Override
        public Instant instant() {
            return now;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }
    }
}
