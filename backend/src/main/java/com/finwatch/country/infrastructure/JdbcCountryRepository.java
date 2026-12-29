package com.finwatch.country.infrastructure;

import com.finwatch.country.application.Country;
import com.finwatch.country.application.Country.IdentityDocument;
import com.finwatch.country.application.Country.Institution;
import com.finwatch.country.application.Country.InstitutionKind;
import com.finwatch.country.application.Country.IntegrationStatus;
import com.finwatch.country.application.Country.Provider;
import com.finwatch.country.application.Country.ProviderKind;
import com.finwatch.country.application.Country.Route;
import com.finwatch.country.application.Country.Services;
import com.finwatch.country.application.Country.SignInType;
import com.finwatch.country.application.Country.Stage;
import com.finwatch.country.application.CountryRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Repository
class JdbcCountryRepository implements CountryRepository {
    private static final String COLUMNS = "code, alpha3_code, name, dialling_code, currency_code";

    private final JdbcTemplate jdbcTemplate;

    JdbcCountryRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public List<Country> findSelectable() {
        return jdbcTemplate.query(
                "SELECT " + COLUMNS + " FROM countries WHERE selectable = TRUE ORDER BY name",
                (rs, rowNum) -> country(rs));
    }

    @Override
    public boolean isSelectable(String code) {
        return Boolean.TRUE.equals(jdbcTemplate.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM countries WHERE code = ? AND selectable = TRUE)",
                Boolean.class,
                code));
    }

    @Override
    public List<String> findWithInstitutions() {
        return jdbcTemplate.queryForList(
                "SELECT DISTINCT institution.country_code FROM country_institutions institution "
                        + "JOIN countries country ON country.code = institution.country_code "
                        + "WHERE country.selectable = TRUE ORDER BY institution.country_code", String.class);
    }

    @Override
    public Optional<Services> findServices(String code) {
        return jdbcTemplate.query(
                        "SELECT " + COLUMNS + ", compliance_review_status FROM countries WHERE code = ?",
                        (rs, rowNum) -> new Services(
                                country(rs),
                                rs.getString("compliance_review_status"),
                                identityDocuments(code),
                                providers(code),
                                institutions(code)),
                        code)
                .stream()
                .findFirst();
    }

    private List<IdentityDocument> identityDocuments(String code) {
        return jdbcTemplate.query(
                "SELECT document_type, name FROM country_identity_documents "
                        + "WHERE country_code = ? AND enabled = TRUE ORDER BY name",
                (rs, rowNum) -> new IdentityDocument(rs.getString("document_type"), rs.getString("name")),
                code);
    }

    private List<Provider> providers(String code) {
        return jdbcTemplate.query(
                "SELECT p.code, p.name, p.kind, p.sign_in_type FROM country_integration_providers c "
                        + "JOIN integration_providers p ON p.code = c.provider_code "
                        + "WHERE c.country_code = ? AND c.enabled = TRUE AND p.enabled = TRUE "
                        + "AND p.stage = 'PRODUCTION' ORDER BY p.name",
                (rs, rowNum) -> new Provider(
                        rs.getString("code"), rs.getString("name"), ProviderKind.valueOf(rs.getString("kind")),
                        rs.getString("sign_in_type") == null ? null : SignInType.valueOf(rs.getString("sign_in_type"))),
                code);
    }

    private List<Institution> institutions(String code) {
        Map<String, List<Route>> routes = new HashMap<>();
        jdbcTemplate.query("SELECT * FROM provider_institutions WHERE country_code = ? ORDER BY preference, provider_code",
                (RowCallbackHandler) rs -> routes
                        .computeIfAbsent(rs.getString("institution_code"), key -> new ArrayList<>())
                        .add(new Route(rs.getString("provider_code"), rs.getString("provider_reference"),
                                Stage.valueOf(rs.getString("stage")))),
                code);
        return jdbcTemplate.query(
                "SELECT * FROM country_institutions WHERE country_code = ? ORDER BY name",
                (rs, rowNum) -> new Institution(
                        InstitutionKind.valueOf(rs.getString("kind")),
                        rs.getString("name"),
                        rs.getString("code"),
                        IntegrationStatus.valueOf(rs.getString("integration_status")),
                        routes.getOrDefault(rs.getString("code"), List.of())),
                code);
    }

    private static Country country(ResultSet rs) throws SQLException {
        return new Country(
                rs.getString("code"),
                rs.getString("alpha3_code"),
                rs.getString("name"),
                rs.getString("dialling_code"),
                rs.getString("currency_code"));
    }
}
