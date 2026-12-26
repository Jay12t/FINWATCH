package com.finwatch.country.api;

import com.finwatch.country.application.Country;
import com.finwatch.country.application.Country.Availability;
import com.finwatch.country.application.Country.IdentityDocument;
import com.finwatch.country.application.Country.InstitutionKind;
import com.finwatch.country.application.Country.ProviderKind;
import com.finwatch.country.application.Country.Services;
import com.finwatch.country.application.CountryService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** The list is public because registration needs it. A country's services require a session. */
@RestController
@RequestMapping("/api/v1/countries")
class CountryController {
    private final CountryService countries;

    CountryController(CountryService countries) {
        this.countries = countries;
    }

    @GetMapping
    List<Country> list() {
        return countries.selectable();
    }

    @GetMapping("/{code}")
    CountryServicesResponse services(@PathVariable String code) {
        return CountryServicesResponse.from(countries.services(code));
    }

    record CountryServicesResponse(
            Country country,
            String complianceReviewStatus,
            Availability identityVerification,
            List<IdentityDocument> identityDocuments,
            Availability accountConnections,
            List<ProviderResponse> providers,
            List<InstitutionResponse> institutions) {
        private static CountryServicesResponse from(Services services) {
            return new CountryServicesResponse(
                    services.country(),
                    services.complianceReviewStatus(),
                    services.availability(ProviderKind.IDENTITY_VERIFICATION),
                    services.identityDocuments(),
                    services.availability(ProviderKind.FINANCIAL_DATA),
                    services.providers().stream()
                            .map(provider -> new ProviderResponse(provider.code(), provider.name(), provider.kind()))
                            .toList(),
                    services.institutions().stream()
                            .map(institution -> new InstitutionResponse(institution.kind(), institution.name()))
                            .toList());
        }
    }

    record InstitutionResponse(InstitutionKind kind, String name) {
    }

    record ProviderResponse(String code, String name, ProviderKind kind) {
    }
}
