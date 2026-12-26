package com.finwatch.identity.api;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.web.util.WebUtils;

import java.io.Serializable;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

/**
 * Keeps the challenge a browser was given in that browser's session. It works once, for five minutes, and
 * a newer one replaces it.
 */
@Component
class PasskeyChallenges {
    static final Duration LIFETIME = Duration.ofMinutes(5);

    private final Clock clock;

    @Autowired
    PasskeyChallenges() {
        this(Clock.systemUTC());
    }

    PasskeyChallenges(Clock clock) {
        this.clock = clock;
    }

    void remember(HttpServletRequest request, Object options) {
        HttpSession session = request.getSession(true);
        synchronized (WebUtils.getSessionMutex(session)) {
            session.setAttribute(name(options.getClass()), new Pending(options, clock.instant().plus(LIFETIME)));
        }
    }

    /** Takes the challenge away before it is checked, so that simultaneous answers cannot share it. */
    <T> Optional<T> take(HttpServletRequest request, Class<T> type) {
        HttpSession session = request.getSession(false);
        if (session == null) {
            return Optional.empty();
        }
        synchronized (WebUtils.getSessionMutex(session)) {
            Object pending = session.getAttribute(name(type));
            session.removeAttribute(name(type));
            return pending instanceof Pending found && clock.instant().isBefore(found.expiresAt())
                    ? Optional.of(type.cast(found.options()))
                    : Optional.empty();
        }
    }

    private static String name(Class<?> type) {
        return PasskeyChallenges.class.getName() + "." + type.getSimpleName();
    }

    private record Pending(Object options, Instant expiresAt) implements Serializable {
    }
}
