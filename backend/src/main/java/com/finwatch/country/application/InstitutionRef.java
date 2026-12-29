package com.finwatch.country.application;

/** One institution in one country. The same code can exist in two countries. */
public record InstitutionRef(String countryCode, String code) {
}
