package com.finwatch;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.finwatch.identity.application.EmailDelivery;
import com.finwatch.identity.application.FinwatchUserPrincipal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

import static com.finwatch.identity.infrastructure.JdbcIdentityRepository.bytes;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@AutoConfigureMockMvc
class CountryIntegrationTest {
    private static final String COUNTRIES = "/api/v1/countries";

    @Container
    private static final MySQLContainer<?> MYSQL =
            new MySQLContainer<>("mysql:8.4").withCommand("--log-bin-trust-function-creators=1");

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", MYSQL::getJdbcUrl);
        registry.add("spring.datasource.username", MYSQL::getUsername);
        registry.add("spring.datasource.password", MYSQL::getPassword);
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @MockBean
    private EmailDelivery emailDelivery;

    private FinwatchUserPrincipal owner;
    private FinwatchUserPrincipal other;

    @BeforeEach
    void createUsers() {
        owner = createUser("owner");
        other = createUser("other");
    }

    @Test
    void theRegistryHoldsEveryIsoCountryOnce() throws Exception {
        Map<String, String> expected = new TreeMap<>();
        for (String code : Locale.getISOCountries()) {
            expected.put(code, new Locale.Builder().setRegion(code).build().getISO3Country());
        }

        JsonNode countries = json(mockMvc.perform(get(COUNTRIES)).andReturn().getResponse(), 200);

        Map<String, String> actual = new TreeMap<>();
        countries.forEach(country -> {
            actual.put(country.path("code").asText(), country.path("alpha3Code").asText());
            assertThat(country.path("diallingCode").asText()).matches("\\+[1-9]\\d{0,2}");
            assertThat(country.path("name").asText()).isNotBlank();
        });
        assertThat(actual).isEqualTo(expected);
        assertThat(countries).hasSize(expected.size());
        assertThat(countries.findValuesAsText("name")).contains("Ghana", "Côte d’Ivoire", "Türkiye");
    }

    @Test
    void registrationStoresTheCountryAndRecordsIt() throws Exception {
        String email = "new-" + UUID.randomUUID() + "@example.test";

        assertThat(register(email, "\"gh\"")).isEqualTo(202);

        assertThat(jdbcTemplate.queryForObject(
                "SELECT country_code FROM users WHERE email = ?", String.class, email)).isEqualTo("GH");
        assertThat(jdbcTemplate.queryForList(
                "SELECT CONCAT(e.action, ' ', e.details ->> '$.country') FROM identity_audit_events e "
                        + "JOIN users u ON u.id = e.user_id WHERE u.email = ?", String.class, email))
                .containsExactly("COUNTRY_SELECTED GH");
    }

    @Test
    void registrationWithoutAKnownCountryCreatesNothing() throws Exception {
        for (String country : List.of("null", "\"\"", "\"ZZ\"", "\"G\"", "\"GHA\"", "\"  \"")) {
            String email = "refused-" + UUID.randomUUID() + "@example.test";
            assertThat(register(email, country)).as(country).isEqualTo(400);
            assertThat(count("SELECT COUNT(*) FROM users WHERE email = ?", email)).isZero();
            verify(emailDelivery, never()).sendVerification(eq(email), anyString());
        }
    }

    @Test
    void anExistingUserWithoutACountryCanCompleteItAndLaterChangeIt() throws Exception {
        assertThat(me(owner).path("countryCode").isNull()).isTrue();
        assertThat(me(owner).path("defaultCurrency").isNull()).isTrue();

        json(choose(owner, "ng"), 204);
        assertThat(me(owner).path("countryCode").asText()).isEqualTo("NG");
        assertThat(me(owner).path("defaultCurrency").asText()).isEqualTo("NGN");
        json(choose(owner, "NG"), 204);
        json(choose(owner, "GB"), 204);

        assertThat(me(owner).path("countryCode").asText()).isEqualTo("GB");
        assertThat(jdbcTemplate.queryForList(
                "SELECT CONCAT(action, ' ', COALESCE(details ->> '$.previousCountry', '-'), ' ', "
                        + "details ->> '$.country') FROM identity_audit_events "
                        + "WHERE user_id = ? AND tenant_id = ? ORDER BY created_at",
                String.class, bytes(owner.userId()), bytes(owner.tenantId())))
                .containsExactly("COUNTRY_SELECTED null NG", "COUNTRY_CHANGED NG GB");
    }

    @Test
    void aCountryCannotBeClearedOrInvented() throws Exception {
        json(choose(owner, "GH"), 204);

        json(choose(owner, "ZZ"), 400);
        json(choose(owner, ""), 400);
        json(send(owner, "{}"), 400);

        assertThat(me(owner).path("countryCode").asText()).isEqualTo("GH");
        assertThatThrownBy(() -> jdbcTemplate.update(
                "UPDATE users SET country_code = 'ZZ' WHERE id = ?", bytes(owner.userId())))
                .isInstanceOf(DataAccessException.class);
    }

    @Test
    void identifiersInTheRequestCannotChangeAnotherUser() throws Exception {
        json(choose(other, "GH"), 204);

        json(send(owner, "{\"countryCode\":\"US\",\"userId\":\"" + other.userId()
                + "\",\"tenantId\":\"" + other.tenantId() + "\"}"), 204);

        assertThat(me(owner).path("countryCode").asText()).isEqualTo("US");
        assertThat(me(other).path("countryCode").asText()).isEqualTo("GH");
        assertThat(mockMvc.perform(put("/api/v1/onboarding/profile").with(csrf())
                        .contentType(APPLICATION_JSON).content("{\"countryCode\":\"GH\"}"))
                .andReturn().getResponse().getStatus()).isEqualTo(401);
    }

    @Test
    void everyServiceIsUnavailableUntilAProviderIsConfigured() throws Exception {
        for (String code : List.of("GH", "US", "NG", "AQ")) {
            JsonNode services = services(code);
            assertThat(services.path("identityVerification").asText()).isEqualTo("UNAVAILABLE");
            assertThat(services.path("accountConnections").asText()).isEqualTo("UNAVAILABLE");
            assertThat(services.path("identityDocuments")).isEmpty();
            assertThat(services.path("providers")).isEmpty();
            assertThat(services.path("complianceReviewStatus").asText()).isEqualTo("NOT_REVIEWED");
        }
        assertThat(count("SELECT COUNT(*) FROM integration_providers")).isZero();
        json(mockMvc.perform(get(COUNTRIES + "/ZZ").with(user(owner))).andReturn().getResponse(), 404);
    }

    @Test
    void eachCountryOffersItsOwnInstitutions() throws Exception {
        assertThat(services("GH").path("institutions").toString())
                .contains("{\"kind\":\"BANK\",\"name\":\"GCB Bank\"}", "{\"kind\":\"MOBILE_MONEY\",\"name\":\"MTN MoMo\"}")
                .doesNotContain("KCB Bank Kenya");
        assertThat(services("KE").path("institutions").toString()).contains("KCB Bank Kenya").doesNotContain("GCB Bank");
        assertThat(services("AQ").path("institutions")).isEmpty();
    }

    @Test
    void aProviderCountsOnlyWhenEnabledBothOverallAndForTheCountry() throws Exception {
        jdbcTemplate.update("INSERT INTO integration_providers (code, name, kind) "
                + "VALUES ('test-only', 'Test only', 'FINANCIAL_DATA')");
        jdbcTemplate.update("INSERT INTO country_integration_providers (country_code, provider_code) "
                + "VALUES ('GH', 'test-only')");
        try {
            assertThat(services("GH").path("accountConnections").asText()).isEqualTo("UNAVAILABLE");
            jdbcTemplate.update("UPDATE country_integration_providers SET enabled = TRUE");
            assertThat(services("GH").path("accountConnections").asText()).isEqualTo("UNAVAILABLE");
            jdbcTemplate.update("UPDATE integration_providers SET enabled = TRUE");
            // Switched on, but never checked.
            assertThat(services("GH").path("accountConnections").asText()).isEqualTo("UNAVAILABLE");
            assertThatThrownBy(() -> jdbcTemplate.update("UPDATE integration_providers SET stage = 'PRODUCTION'"))
                    .as("without evidence").isInstanceOf(org.springframework.dao.DataAccessException.class);
            jdbcTemplate.update("UPDATE integration_providers SET stage = 'PRODUCTION', sign_in_type = 'BANK_PAGE', "
                    + "evidence_url = 'https://test', checked_on = '2026-01-01'");

            assertThat(services("GH").path("accountConnections").asText()).isEqualTo("AVAILABLE");
            assertThat(services("GH").path("identityVerification").asText()).isEqualTo("UNAVAILABLE");
            assertThat(services("KE").path("accountConnections").asText()).isEqualTo("UNAVAILABLE");
        } finally {
            jdbcTemplate.update("DELETE FROM country_integration_providers");
            jdbcTemplate.update("DELETE FROM integration_providers");
        }
    }

    @Test
    void aCountryWithdrawnFromTheListCannotBeChosenButStaysOnExistingUsers() throws Exception {
        json(choose(owner, "TV"), 204);
        jdbcTemplate.update("UPDATE countries SET selectable = FALSE WHERE code = 'TV'");
        try {
            json(choose(other, "TV"), 400);
            assertThat(me(owner).path("countryCode").asText()).isEqualTo("TV");
            assertThat(json(mockMvc.perform(get(COUNTRIES)).andReturn().getResponse(), 200)
                    .findValuesAsText("code")).doesNotContain("TV");
        } finally {
            jdbcTemplate.update("UPDATE countries SET selectable = TRUE WHERE code = 'TV'");
        }
    }

    private int register(String email, String countryJson) throws Exception {
        return mockMvc.perform(post("/api/v1/auth/register").with(csrf()).contentType(APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"displayName\":\"New\","
                                + "\"password\":\"correct-horse-battery\",\"dateOfBirth\":\"1990-01-01\","
                                + "\"termsAccepted\":true,\"privacyAccepted\":true,\"countryCode\":"
                                + countryJson + "}"))
                .andReturn().getResponse().getStatus();
    }

    private MockHttpServletResponse choose(FinwatchUserPrincipal principal, String code) throws Exception {
        return send(principal, "{\"countryCode\":\"" + code + "\"}");
    }

    private MockHttpServletResponse send(FinwatchUserPrincipal principal, String body) throws Exception {
        return mockMvc.perform(put("/api/v1/onboarding/profile").with(user(principal)).with(csrf())
                .contentType(APPLICATION_JSON).content(body)).andReturn().getResponse();
    }

    private JsonNode me(FinwatchUserPrincipal principal) throws Exception {
        return json(mockMvc.perform(get("/api/v1/auth/me").with(user(principal))).andReturn().getResponse(), 200);
    }

    private JsonNode services(String code) throws Exception {
        return json(mockMvc.perform(get(COUNTRIES + "/" + code).with(user(owner))).andReturn().getResponse(), 200);
    }

    private JsonNode json(MockHttpServletResponse response, int expectedStatus) throws Exception {
        String body = response.getContentAsString(StandardCharsets.UTF_8);
        assertThat(response.getStatus()).as(body).isEqualTo(expectedStatus);
        return objectMapper.readTree(body);
    }

    private long count(String sql, Object... parameters) {
        Long value = jdbcTemplate.queryForObject(sql, Long.class, parameters);
        return value == null ? 0 : value;
    }

    private FinwatchUserPrincipal createUser(String name) {
        UUID tenantId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        String email = name + "-" + userId + "@example.test";
        jdbcTemplate.update("INSERT INTO tenants (id, name, status, tenant_type) VALUES (?, ?, 'ACTIVE', 'PERSONAL')",
                bytes(tenantId), name);
        jdbcTemplate.update("INSERT INTO users (id, email, display_name, password_hash, status) "
                + "VALUES (?, ?, ?, 'test-hash', 'ACTIVE')", bytes(userId), email, name);
        jdbcTemplate.update("INSERT INTO tenant_memberships (id, tenant_id, user_id, role, status) "
                + "VALUES (?, ?, ?, 'OWNER', 'ACTIVE')", bytes(UUID.randomUUID()), bytes(tenantId), bytes(userId));
        return new FinwatchUserPrincipal(userId, tenantId, email, name, "test-hash", "OWNER", 0, true);
    }
}
