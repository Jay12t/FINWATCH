package com.finwatch.country.application;

import java.util.List;

/** {@code currencyCode} is null for the few territories that have no currency of their own. */
public record Country(String code, String alpha3Code, String name, String diallingCode, String currencyCode) {

    public enum ProviderKind { IDENTITY_VERIFICATION, FINANCIAL_DATA }

    public enum Availability { AVAILABLE, UNAVAILABLE }

    public record IdentityDocument(String type, String name) {
    }

    public record Provider(String code, String name, ProviderKind kind) {
    }

    public enum InstitutionKind { BANK, MOBILE_MONEY }

    /** How far FINWATCH has come with an institution. Only {@code ACTIVE} means it can be connected. */
    public enum IntegrationStatus {
        /** Only a name. FINWATCH has no way to connect to it. */
        REGISTERED,
        IN_DEVELOPMENT,
        /** The institution offers a place to test with made-up data. */
        SANDBOX_AVAILABLE,
        PENDING_APPROVAL,
        ACTIVE,
        TEMPORARILY_UNAVAILABLE
    }

    /**
     * An institution people in a country use.
     *
     * @param providerCode who FINWATCH reads its data from, or null
     * @param providerReference how that provider names the institution, or null
     */
    public record Institution(
            InstitutionKind kind,
            String name,
            String code,
            IntegrationStatus status,
            String providerCode,
            String providerReference) {
    }

    /** What FINWATCH can offer in a country today, using only enabled configuration. */
    public record Services(
            Country country,
            String complianceReviewStatus,
            List<IdentityDocument> identityDocuments,
            List<Provider> providers,
            List<Institution> institutions) {

        public Availability availability(ProviderKind kind) {
            return providers.stream().anyMatch(provider -> provider.kind() == kind)
                    ? Availability.AVAILABLE
                    : Availability.UNAVAILABLE;
        }
    }
}
