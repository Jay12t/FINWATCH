package com.finwatch.country.application;

import java.util.List;

/** {@code currencyCode} is null for the few territories that have no currency of their own. */
public record Country(String code, String alpha3Code, String name, String diallingCode, String currencyCode) {

    public enum ProviderKind { IDENTITY_VERIFICATION, FINANCIAL_DATA }

    public enum Availability { AVAILABLE, UNAVAILABLE }

    public record IdentityDocument(String type, String name) {
    }

    /** Where people type their bank login. FINWATCH offers only the first. */
    public enum SignInType { BANK_PAGE, PROVIDER_PAGE }

    /** How far a provider has been checked. Only {@code PRODUCTION} can be connected. */
    public enum Stage { UNSUPPORTED, RESEARCH, SANDBOX, UAT, PRODUCTION, SUSPENDED }

    /** @param signIn null when it is not known, or not needed */
    public record Provider(String code, String name, ProviderKind kind, SignInType signIn) {
    }

    /** @param reference how the provider names the institution, or null */
    public record Route(String providerCode, String reference, Stage stage) {
    }

    public enum InstitutionKind { BANK, MOBILE_MONEY }

    /** What people are told about an institution. {@code ACTIVE} comes only from a working route, never from this list. */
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
     * @param status what to say while no route works
     * @param routes the providers that can serve it, the preferred one first
     */
    public record Institution(
            InstitutionKind kind,
            String name,
            String code,
            IntegrationStatus status,
            List<Route> routes) {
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
