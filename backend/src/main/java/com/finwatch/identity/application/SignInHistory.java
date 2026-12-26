package com.finwatch.identity.application;

import com.finwatch.identity.infrastructure.JdbcSignInRepository;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * Who opened an account, when, and on what kind of device, so that a person can spot a stranger. It keeps no
 * address, location, password or code.
 */
@Service
public class SignInHistory {
    private static final String CURRENT = SignInHistory.class.getName() + ".current";

    private final JdbcSignInRepository repository;
    /** Spring supplies the request that is being answered. */
    private final HttpServletRequest request;

    SignInHistory(JdbcSignInRepository repository, HttpServletRequest request) {
        this.repository = repository;
        this.request = request;
    }

    /** Called just before the session opens, so nobody gets in without being recorded. */
    @Transactional
    public void signedIn(UUID userId, Action action) {
        UUID id = record(userId, action);
        repository.removeOldSignIns(userId);
        request.getSession(true).setAttribute(CURRENT, id);
    }

    /** Does nothing when nobody active has this email address. */
    public void signInFailed(String email) {
        repository.addForEmail(UUID.randomUUID(), email.trim().toLowerCase(Locale.ROOT),
                Action.SIGN_IN_FAILED, device());
    }

    public UUID record(UUID userId, Action action) {
        UUID id = UUID.randomUUID();
        repository.addForUser(id, userId, action, device());
        return id;
    }

    /** Wrong passwords are added up by day, so that a guesser cannot push real sign-ins off the list. */
    public List<Entry> list(UUID userId) {
        Object current = request.getSession(true).getAttribute(CURRENT);
        return Stream.concat(
                        repository.findEvents(userId).stream(),
                        repository.countFailures(userId).stream())
                .sorted(Comparator.comparing(JdbcSignInRepository.Event::at).reversed())
                .map(event -> new Entry(
                        event.action(), event.device(), event.at(), event.count(),
                        event.id() != null && event.id().equals(current)))
                .toList();
    }

    private String device() {
        return DeviceName.from(request.getHeader("User-Agent"));
    }

    public enum Action {
        SIGNED_IN,
        SIGNED_IN_WITH_PASSKEY,
        SIGN_IN_FAILED,
        PASSWORD_CHANGED,
        PASSWORD_RESET,
        PASSKEY_ADDED,
        PASSKEY_REMOVED
    }

    /** {@code device} is null for entries made before devices were recorded. */
    public record Entry(Action action, String device, Instant at, int count, boolean current) {
    }
}
