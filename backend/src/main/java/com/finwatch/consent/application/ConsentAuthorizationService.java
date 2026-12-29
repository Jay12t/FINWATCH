package com.finwatch.consent.application;

import com.finwatch.consent.domain.ConsentPurpose;
import com.finwatch.consent.domain.ConsentScope;
import com.finwatch.country.application.InstitutionRef;
import com.finwatch.identity.application.FinwatchUserPrincipal;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Decides whether a provider may be used for one thing, now. The person and workspace come from the
 * signed-in session, never from a request.
 */
@Service
public class ConsentAuthorizationService {
    private final ConsentRepository repository;

    public ConsentAuthorizationService(ConsentRepository repository) {
        this.repository = repository;
    }

    /**
     * Must be called again before every provider operation. The answer is read from the database each
     * time, so a revoked consent stops the next operation.
     *
     * @param institution the one institution to read, or null for a consent that names none
     */
    @Transactional(readOnly = true)
    public AuthorizedAccess authorize(
            FinwatchUserPrincipal principal,
            String providerCode,
            InstitutionRef institution,
            ConsentPurpose purpose,
            ConsentScope scope) {
        if (principal == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "An authenticated user is required");
        }
        return repository.findAuthorizing(principal.tenantId(), principal.userId(), providerCode, institution, purpose, scope)
                .map(consentId -> new AuthorizedAccess(
                        consentId, principal.tenantId(), principal.userId(), providerCode, institution, purpose, scope))
                // One answer for every reason, so it does not reveal which check failed.
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.FORBIDDEN, "You have not given permission for this, or it has ended."));
    }
}
