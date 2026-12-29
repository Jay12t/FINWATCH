package com.finwatch.connection.domain;

import com.finwatch.country.application.InstitutionRef;

import java.time.Instant;
import java.util.UUID;

/**
 * One person's link to one institution, through one provider.
 *
 * @param lastError why the last update stopped, or null
 * @param updateWaiting the provider said there is something new
 */
public record ProviderConnection(
        UUID id,
        UUID tenantId,
        UUID userId,
        UUID consentId,
        String providerCode,
        String countryCode,
        String institutionCode,
        String institutionName,
        ConnectionStatus status,
        String providerReference,
        boolean updateWaiting,
        Instant lastSyncedAt,
        String lastError) {

    public InstitutionRef institution() {
        return new InstitutionRef(countryCode, institutionCode);
    }
}
