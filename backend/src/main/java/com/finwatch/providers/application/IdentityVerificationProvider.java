package com.finwatch.providers.application;

import com.finwatch.consent.application.AuthorizedAccess;

import java.net.URI;

/**
 * Confirms who someone is. Documents are entered on the provider's own page, so FINWATCH never receives
 * them. A confirmed identity gives no access to financial data.
 */
public interface IdentityVerificationProvider extends IntegrationProvider {
    StartedVerification start(AuthorizedAccess access, String documentType);

    Outcome outcome(AuthorizedAccess access, String providerReference);

    record StartedVerification(String providerReference, URI hostedPage) {
    }

    enum Outcome { PENDING, MANUAL_REVIEW, VERIFIED, REJECTED }
}
