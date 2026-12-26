package com.finwatch.country.application;

import com.finwatch.country.application.Country.Services;

import java.util.List;
import java.util.Optional;

public interface CountryRepository {
    List<Country> findSelectable();

    boolean isSelectable(String code);

    Optional<Services> findServices(String code);
}
