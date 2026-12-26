package com.finwatch.consent.domain;

import java.time.LocalDateTime;
import java.util.Set;
import java.util.UUID;

/** {@code status} is already EXPIRED once the end date has passed, even before that is recorded. */
public record Consent(
        UUID id,
        String providerCode,
        ConsentPurpose purpose,
        Set<ConsentScope> scopes,
        String policyVersion,
        ConsentStatus status,
        LocalDateTime grantedAt,
        LocalDateTime expiresAt,
        LocalDateTime revokedAt) {
}
