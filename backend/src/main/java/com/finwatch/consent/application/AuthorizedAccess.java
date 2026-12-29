package com.finwatch.consent.application;

import com.finwatch.consent.domain.ConsentPurpose;
import com.finwatch.consent.domain.ConsentScope;
import com.finwatch.country.application.InstitutionRef;

import java.util.UUID;

/**
 * Proof that one provider operation was authorized. Only {@link ConsentAuthorizationService} can create
 * it, and provider interfaces ask for it, so a provider cannot be called without a consent check.
 */
public final class AuthorizedAccess {
    private final UUID consentId;
    private final UUID tenantId;
    private final UUID userId;
    private final String providerCode;
    private final InstitutionRef institution;
    private final ConsentPurpose purpose;
    private final ConsentScope scope;

    AuthorizedAccess(
            UUID consentId,
            UUID tenantId,
            UUID userId,
            String providerCode,
            InstitutionRef institution,
            ConsentPurpose purpose,
            ConsentScope scope) {
        this.consentId = consentId;
        this.tenantId = tenantId;
        this.userId = userId;
        this.providerCode = providerCode;
        this.institution = institution;
        this.purpose = purpose;
        this.scope = scope;
    }

    public UUID consentId() {
        return consentId;
    }

    public UUID tenantId() {
        return tenantId;
    }

    public UUID userId() {
        return userId;
    }

    public String providerCode() {
        return providerCode;
    }

    /** Null for an identity check. */
    public InstitutionRef institution() {
        return institution;
    }

    public ConsentPurpose purpose() {
        return purpose;
    }

    public ConsentScope scope() {
        return scope;
    }
}
