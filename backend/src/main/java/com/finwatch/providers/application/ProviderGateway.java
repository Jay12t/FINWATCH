package com.finwatch.providers.application;

import com.finwatch.consent.application.AuthorizedAccess;
import com.finwatch.consent.application.ConsentAuthorizationService;
import com.finwatch.consent.domain.ConsentPurpose;
import com.finwatch.consent.domain.ConsentScope;
import com.finwatch.country.application.InstitutionRef;
import com.finwatch.identity.application.FinwatchUserPrincipal;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.Optional;
import java.util.function.BiFunction;

/** The way to call a provider. It checks consent for each operation, just before the operation. */
@Service
public class ProviderGateway {
    private final ConsentAuthorizationService authorization;
    private final ObjectProvider<IntegrationProvider> adapters;

    public ProviderGateway(
            ConsentAuthorizationService authorization, ObjectProvider<IntegrationProvider> adapters) {
        this.authorization = authorization;
        this.adapters = adapters;
    }

    public <T> T verifyIdentity(
            FinwatchUserPrincipal principal,
            String providerCode,
            BiFunction<IdentityVerificationProvider, AuthorizedAccess, T> operation) {
        return call(principal, providerCode, null, IdentityVerificationProvider.class,
                ConsentPurpose.IDENTITY_VERIFICATION, ConsentScope.VERIFY_IDENTITY, operation);
    }

    public <T> T readFinancialData(
            FinwatchUserPrincipal principal,
            String providerCode,
            InstitutionRef institution,
            ConsentScope scope,
            BiFunction<FinancialDataProvider, AuthorizedAccess, T> operation) {
        return call(principal, providerCode, institution, FinancialDataProvider.class,
                ConsentPurpose.FINANCIAL_DATA_ACCESS, scope, operation);
    }

    /** The adapter itself, for the few things that need no consent. Reading data always goes through the gateway. */
    public Optional<FinancialDataProvider> financialProvider(String providerCode) {
        return find(providerCode, FinancialDataProvider.class);
    }

    private <P extends IntegrationProvider> Optional<P> find(String providerCode, Class<P> type) {
        return adapters.stream()
                .filter(candidate -> type.isInstance(candidate) && candidate.code().equals(providerCode))
                .map(type::cast)
                .findFirst();
    }

    private <P extends IntegrationProvider, T> T call(
            FinwatchUserPrincipal principal,
            String providerCode,
            InstitutionRef institution,
            Class<P> type,
            ConsentPurpose purpose,
            ConsentScope scope,
            BiFunction<P, AuthorizedAccess, T> operation) {
        AuthorizedAccess access = authorization.authorize(principal, providerCode, institution, purpose, scope);
        P adapter = find(providerCode, type)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.SERVICE_UNAVAILABLE, "This provider is not available."));
        return operation.apply(adapter, access);
    }
}
