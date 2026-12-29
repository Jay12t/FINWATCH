package com.finwatch.consent.application;

import com.finwatch.consent.domain.Consent;
import com.finwatch.consent.domain.ConsentPurpose;
import com.finwatch.consent.domain.ConsentScope;
import com.finwatch.country.application.Country.ProviderKind;
import com.finwatch.country.application.CountryService;
import com.finwatch.country.application.InstitutionRef;
import com.finwatch.identity.application.IdentityService;
import com.finwatch.identity.infrastructure.JdbcIdentityRepository.Residence;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Service
@Transactional
public class ConsentService {
    private final ConsentRepository repository;
    private final IdentityService identity;
    private final CountryService countries;
    private final ApplicationEventPublisher events;
    private final String policyVersion;

    public ConsentService(
            ConsentRepository repository,
            IdentityService identity,
            CountryService countries,
            ApplicationEventPublisher events,
            @Value("${finwatch.legal.privacy-version}") String policyVersion) {
        this.repository = repository;
        this.identity = identity;
        this.countries = countries;
        this.events = events;
        this.policyVersion = policyVersion;
    }

    public String policyVersion() {
        return policyVersion;
    }

    /**
     * @param institution the one institution it is for, or null
     * @param acceptedPolicyVersion the one the person was shown, so nobody agrees to unseen text
     */
    public Consent grant(
            UUID tenantId,
            UUID userId,
            String providerCode,
            InstitutionRef institution,
            ConsentPurpose purpose,
            Set<ConsentScope> scopes,
            String acceptedPolicyVersion) {
        if (!purpose.allows(scopes)) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Choose only permissions that belong to this purpose.");
        }
        if (!policyVersion.equals(acceptedPolicyVersion)) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "The privacy policy has changed. Read it again before agreeing.");
        }
        if (!repository.lockMembership(tenantId, userId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "You are not a member of this workspace.");
        }
        requireOffered(userId, providerCode, institution, purpose);
        repository.closeExpired(tenantId, userId, providerCode, institution, purpose);
        if (repository.hasActive(tenantId, userId, providerCode, institution, purpose)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "You already gave this provider permission for this purpose. Revoke it before changing it.");
        }
        UUID id = repository.grant(tenantId, userId, providerCode, institution, purpose, scopes, policyVersion);
        return get(tenantId, userId, id);
    }

    /** Revoking again changes nothing and reports the consent as it stands. */
    public Consent revoke(UUID tenantId, UUID userId, UUID consentId) {
        if (repository.revoke(tenantId, userId, consentId)) {
            events.publishEvent(new ConsentRevoked(tenantId, userId, consentId));
        }
        return get(tenantId, userId, consentId);
    }

    @Transactional(readOnly = true)
    public Consent get(UUID tenantId, UUID userId, UUID consentId) {
        return repository.find(tenantId, userId, consentId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Consent not found."));
    }

    @Transactional(readOnly = true)
    public List<Consent> list(UUID tenantId, UUID userId, boolean activeOnly) {
        return repository.findAll(tenantId, userId, activeOnly);
    }

    public record ConsentRevoked(UUID tenantId, UUID userId, UUID consentId) {
    }

    private void requireOffered(
            UUID userId, String providerCode, InstitutionRef institution, ConsentPurpose purpose) {
        ProviderKind kind = switch (purpose) {
            case IDENTITY_VERIFICATION -> ProviderKind.IDENTITY_VERIFICATION;
            case FINANCIAL_DATA_ACCESS -> ProviderKind.FINANCIAL_DATA;
        };
        boolean offered = (institution == null
                        ? identity.residence(userId).map(Residence::countryCode)
                        : Optional.of(institution.countryCode()))
                .map(country -> countries.services(country).providers().stream()
                        .anyMatch(provider -> provider.kind() == kind && provider.code().equals(providerCode)))
                .orElse(false);
        if (!offered) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "This provider is not available for this purpose in that country.");
        }
    }
}
