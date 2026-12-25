package com.finwatch.identity.application;

import com.finwatch.country.application.CountryService;
import com.finwatch.identity.infrastructure.JdbcIdentityRepository;
import com.finwatch.identity.infrastructure.JdbcIdentityRepository.OnboardingRecord;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.UUID;

@Service
public class OnboardingService {
    private final JdbcIdentityRepository repository;
    private final CountryService countries;

    public OnboardingService(JdbcIdentityRepository repository, CountryService countries) {
        this.repository = repository;
        this.countries = countries;
    }

    public OnboardingStatus status(UUID userId) {
        OnboardingRecord record = repository.findOnboardingRecord(userId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.UNAUTHORIZED, "An active user is required."));
        return new OnboardingStatus(
                record.countryCode(),
                record.profileComplete(),
                record.identityVerificationStatus(),
                record.securityQuestionConfigured());
    }

    @Transactional
    public void completeProfile(UUID tenantId, UUID userId, String suppliedCountryCode) {
        String countryCode = countries.requireSelectable(suppliedCountryCode);
        String previous = repository.lockCountryCode(userId).orElse(null);
        repository.updateCountryCode(userId, countryCode);
        if (!countryCode.equals(previous)) {
            repository.auditCountry(tenantId, userId, previous, countryCode);
        }
    }

    public record OnboardingStatus(
            String countryCode,
            boolean profileComplete,
            String identityVerificationStatus,
            boolean securityQuestionConfigured) {
    }
}
