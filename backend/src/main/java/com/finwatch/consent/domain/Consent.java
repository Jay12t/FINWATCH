package com.finwatch.consent.domain;

import com.finwatch.country.application.InstitutionRef;
import java.time.LocalDateTime;
import java.util.Set;
import java.util.UUID;

/** {@code status} is already EXPIRED once the end date has passed, even before that is recorded. */
public record Consent(
        UUID id,
        String providerCode,
        /** Null when the consent is not for one institution, as with an identity check. */
        InstitutionRef institution,
        ConsentPurpose purpose,
        Set<ConsentScope> scopes,
        String policyVersion,
        ConsentStatus status,
        LocalDateTime grantedAt,
        LocalDateTime expiresAt,
        LocalDateTime revokedAt) {
}
