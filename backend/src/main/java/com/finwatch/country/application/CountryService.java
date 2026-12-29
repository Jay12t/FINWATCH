package com.finwatch.country.application;

import com.finwatch.country.application.Country.Services;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Locale;

@Service
@Transactional(readOnly = true)
public class CountryService {
    private final CountryRepository repository;

    public CountryService(CountryRepository repository) {
        this.repository = repository;
    }

    public List<Country> selectable() {
        return repository.findSelectable();
    }

    /** The countries for which institutions are listed. */
    public List<Services> withInstitutions() {
        return repository.findWithInstitutions().stream().map(this::services).toList();
    }

    public Services services(String code) {
        return repository.findServices(normalize(code))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Country not found."));
    }

    /** Returns the registry's code for a country a user may choose, or rejects the request. */
    public String requireSelectable(String suppliedCode) {
        String code = normalize(suppliedCode);
        if (!repository.isSelectable(code)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose your country from the list.");
        }
        return code;
    }

    private static String normalize(String code) {
        return code == null ? "" : code.trim().toUpperCase(Locale.ROOT);
    }
}
