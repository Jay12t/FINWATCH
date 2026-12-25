package com.finwatch.identity.application;

import com.finwatch.identity.infrastructure.JdbcIdentityRepository;
import com.finwatch.identity.infrastructure.JdbcIdentityRepository.OnboardingRecord;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.Arrays;
import java.util.Locale;
import java.util.UUID;

@Service
public class OnboardingService {
    private final JdbcIdentityRepository repository;

    public OnboardingService(JdbcIdentityRepository repository) {
        this.repository = repository;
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
    public void completeProfile(UUID userId, String suppliedCountryCode) {
        if (suppliedCountryCode == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose your country of residence.");
        }
        String countryCode = suppliedCountryCode.trim().toUpperCase(Locale.ROOT);
        if (!Arrays.asList(Locale.getISOCountries()).contains(countryCode)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Enter a valid ISO country code.");
        }
        repository.updateCountryCode(userId, countryCode);
    }

    public record OnboardingStatus(
            String countryCode,
            boolean profileComplete,
            String identityVerificationStatus,
            boolean securityQuestionConfigured) {
    }
}
