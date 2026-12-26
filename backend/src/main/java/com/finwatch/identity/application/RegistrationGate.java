package com.finwatch.identity.application;

import com.finwatch.identity.infrastructure.JdbcIdentityRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Locale;

/** Decides who may join: anyone, or only people with the invitation code, up to a number of people. */
@Component
public class RegistrationGate {
    /** Short is enough: AttemptLimiter allows 20 tries an hour from one address, and max-people caps the rest. */
    static final int SHORTEST_CODE = 5;

    private final JdbcIdentityRepository repository;
    private final String code;
    private final int maxPeople;

    RegistrationGate(
            JdbcIdentityRepository repository,
            @Value("${finwatch.registration.invite-code}") String code,
            @Value("${finwatch.registration.max-people}") int maxPeople) {
        this.repository = repository;
        String wanted = normalize(code);
        this.code = wanted.equals("OPEN") ? "" : wanted;
        this.maxPeople = maxPeople;
        if (!this.code.isEmpty() && this.code.length() < SHORTEST_CODE) {
            throw new IllegalStateException(
                    "The FINWATCH invitation code needs at least " + SHORTEST_CODE + " characters.");
        }
    }

    public boolean invitationRequired() {
        return !code.isEmpty();
    }

    /** Runs before the email address is looked at, so the answer never tells who is registered. */
    public void check(String suppliedCode) {
        if (invitationRequired() && !MessageDigest.isEqual(
                code.getBytes(StandardCharsets.UTF_8), normalize(suppliedCode).getBytes(StandardCharsets.UTF_8))) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "That invitation code is not right. Check it and try again.");
        }
        if (maxPeople > 0 && repository.countPeople() >= maxPeople) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "FINWATCH is full for now. Please try again later.");
        }
    }

    /** Phones add spaces and capitals, so neither matters. */
    private static String normalize(String value) {
        return value == null ? "" : value.replaceAll("\\s", "").toUpperCase(Locale.ROOT);
    }
}
