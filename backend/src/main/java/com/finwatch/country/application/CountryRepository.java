package com.finwatch.country.application;

import com.finwatch.country.application.Country.Services;

import java.util.List;
import java.util.Optional;

public interface CountryRepository {
    List<Country> findSelectable();

    boolean isSelectable(String code);

    /** The codes of the countries for which institutions are listed. */
    List<String> findWithInstitutions();

    Optional<Services> findServices(String code);
}
