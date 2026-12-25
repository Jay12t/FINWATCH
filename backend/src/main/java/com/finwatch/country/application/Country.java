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

    /** What FINWATCH can offer in a country today, using only enabled configuration. */
    public record Services(
            Country country,
            String complianceReviewStatus,
            List<IdentityDocument> identityDocuments,
            List<Provider> providers) {

        public Availability availability(ProviderKind kind) {
            return providers.stream().anyMatch(provider -> provider.kind() == kind)
                    ? Availability.AVAILABLE
                    : Availability.UNAVAILABLE;
        }
    }
}
