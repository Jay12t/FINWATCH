package com.finwatch.consent.application;

import com.finwatch.consent.domain.Consent;
import com.finwatch.consent.domain.ConsentPurpose;
import com.finwatch.consent.domain.ConsentScope;
import com.finwatch.country.application.InstitutionRef;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** Every method is limited to one person in one workspace. Times come from the database clock. */
public interface ConsentRepository {
    /** Makes one person's consent changes happen one after another. False when they are not a member. */
    boolean lockMembership(UUID tenantId, UUID userId);

    /** Records the end of a consent whose date has passed, so that a new one can be given. */
    void closeExpired(
            UUID tenantId, UUID userId, String providerCode, InstitutionRef institution, ConsentPurpose purpose);

    boolean hasActive(
            UUID tenantId, UUID userId, String providerCode, InstitutionRef institution, ConsentPurpose purpose);

    UUID grant(
            UUID tenantId,
            UUID userId,
            String providerCode,
            InstitutionRef institution,
            ConsentPurpose purpose,
            Set<ConsentScope> scopes,
            String policyVersion);

    /** False when there was no active consent with this ID to revoke. */
    boolean revoke(UUID tenantId, UUID userId, UUID consentId);

    Optional<Consent> find(UUID tenantId, UUID userId, UUID consentId);

    /** Newest first. */
    List<Consent> findAll(UUID tenantId, UUID userId, boolean activeOnly);

    /**
     * The consent that allows this scope now. Empty unless the person, membership, workspace, provider
     * and the provider's service for that institution are all active too. A null institution matches only a
     * consent that names none.
     */
    Optional<UUID> findAuthorizing(
            UUID tenantId,
            UUID userId,
            String providerCode,
            InstitutionRef institution,
            ConsentPurpose purpose,
            ConsentScope scope);
}
