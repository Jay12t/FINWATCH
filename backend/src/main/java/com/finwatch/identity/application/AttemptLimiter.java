package com.finwatch.identity.application;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Slows down password guessing and stops FINWATCH being used to flood an inbox. Counts live in memory,
 * like sign-in sessions, so they suit the single backend process and start again when it restarts.
 */
@Component
public class AttemptLimiter {
    static final int SIGN_INS_PER_PERSON_AND_ADDRESS = 5;
    /** Higher, because one person must not be able to lock another out easily from elsewhere. */
    static final int SIGN_INS_PER_PERSON = 50;
    /** Higher, because many people can share one address on a mobile network. */
    static final int SIGN_INS_PER_ADDRESS = 50;
    /** Counted when a challenge is given, because each one can be answered once. */
    static final int PASSKEYS_PER_ADDRESS = 50;
    static final int RECOVERIES_PER_PERSON = 3;
    static final Duration SIGN_IN_WINDOW = Duration.ofMinutes(15);
    static final Duration EMAIL_WINDOW = Duration.ofHours(1);
    private static final int MAX_TRACKED = 20_000;

    private final ConcurrentHashMap<String, Attempts> attempts = new ConcurrentHashMap<>();
    private final int emailsPerAddress;
    private final Clock clock;

    @Autowired
    public AttemptLimiter(@Value("${finwatch.limits.emails-per-address:20}") int emailsPerAddress) {
        this(emailsPerAddress, Clock.systemUTC());
    }

    AttemptLimiter(int emailsPerAddress, Clock clock) {
        this.emailsPerAddress = emailsPerAddress;
        this.clock = clock;
    }

    /** Counts the attempt before the password is checked, so simultaneous guesses cannot slip through. */
    public void beforeSignIn(String email, String address) {
        String message = "Too many sign-in attempts. Try again in 15 minutes.";
        String person = normalize(email);
        count(signInKey(person, address), SIGN_INS_PER_PERSON_AND_ADDRESS, SIGN_IN_WINDOW, message);
        count("sign-in-person|" + person, SIGN_INS_PER_PERSON, SIGN_IN_WINDOW, message);
        count("sign-in-address|" + address, SIGN_INS_PER_ADDRESS, SIGN_IN_WINDOW, message);
    }

    /** Only wrong passwords should count, so a correct one gives its attempt back. */
    public void signedIn(String email, String address) {
        String person = normalize(email);
        attempts.remove(signInKey(person, address));
        giveBack("sign-in-person|" + person);
        giveBack("sign-in-address|" + address);
    }

    /** Kept apart from passwords, so that neither can block the other. */
    public void beforePasskey(String address) {
        count("passkey-address|" + address, PASSKEYS_PER_ADDRESS, SIGN_IN_WINDOW,
                "Too many passkey attempts. Sign in with your password, or try again in 15 minutes.");
    }

    public void passkeyAccepted(String address) {
        giveBack("passkey-address|" + address);
    }

    public void beforeEmail(String address) {
        count("email-address|" + address, emailsPerAddress, EMAIL_WINDOW,
                "Too many requests. Try again in an hour.");
    }

    /** Applies whether or not the account exists, so it does not reveal which addresses are registered. */
    public void beforeRecovery(String email, String address) {
        beforeEmail(address);
        count("recovery-person|" + normalize(email), RECOVERIES_PER_PERSON, EMAIL_WINDOW,
                "Too many recovery requests. Check your inbox, or try again in an hour.");
    }

    private void count(String key, int limit, Duration window, String message) {
        Instant now = clock.instant();
        if (attempts.size() >= MAX_TRACKED) {
            attempts.values().removeIf(entry -> !entry.endsAt().isAfter(now));
        }
        Attempts current = attempts.compute(key, (ignored, previous) ->
                previous == null || !previous.endsAt().isAfter(now)
                        ? new Attempts(1, now.plus(window))
                        : new Attempts(Math.min(previous.count() + 1, limit + 1), previous.endsAt()));
        if (current.count() > limit) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, message);
        }
    }

    private void giveBack(String key) {
        attempts.computeIfPresent(key, (ignored, entry) ->
                entry.count() <= 1 ? null : new Attempts(entry.count() - 1, entry.endsAt()));
    }

    private static String signInKey(String person, String address) {
        return "sign-in|" + address + "|" + person;
    }

    private static String normalize(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }

    private record Attempts(int count, Instant endsAt) {
    }
}
