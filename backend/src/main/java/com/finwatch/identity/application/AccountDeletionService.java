package com.finwatch.identity.application;

import com.finwatch.identity.infrastructure.JdbcAccountEraser;
import com.finwatch.identity.infrastructure.JdbcIdentityRepository;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.UUID;

/** Permanently erases a person's FINWATCH account and everything in their personal workspace. */
@Service
public class AccountDeletionService {
    private final JdbcAccountEraser eraser;
    private final JdbcIdentityRepository identities;
    private final PasswordEncoder passwordEncoder;
    private final ApplicationEventPublisher events;

    AccountDeletionService(
            JdbcAccountEraser eraser,
            JdbcIdentityRepository identities,
            PasswordEncoder passwordEncoder,
            ApplicationEventPublisher events) {
        this.eraser = eraser;
        this.identities = identities;
        this.passwordEncoder = passwordEncoder;
        this.events = events;
    }

    @Transactional
    public void delete(FinwatchUserPrincipal principal, String password, Reason reason, String comment) {
        String passwordHash = identities.lockPasswordHash(principal.userId())
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.UNAUTHORIZED, "An active user is required."));
        if (!passwordEncoder.matches(password, passwordHash)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "That password is not correct.");
        }
        if (!eraser.ownsPersonalTenantAlone(principal.tenantId(), principal.userId())) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "This workspace is shared, so it cannot be deleted here.");
        }
        events.publishEvent(new AccountErasing(principal.tenantId(), principal.userId()));
        eraser.erase(principal.tenantId(), principal.userId());
        if (reason != null) {
            eraser.saveSurvey(reason, comment == null || comment.isBlank() ? null : comment.trim());
        }
    }

    /** Sent just before the rows go, for modules that must also tell someone outside FINWATCH. */
    public record AccountErasing(UUID tenantId, UUID userId) {
    }

    public enum Reason { NOT_USEFUL, MISSING_FEATURES, HARD_TO_USE, PRIVACY, USING_ANOTHER_APP, OTHER }
}
