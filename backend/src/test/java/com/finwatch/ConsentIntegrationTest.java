package com.finwatch;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.finwatch.consent.application.AuthorizedAccess;
import com.finwatch.consent.application.ConsentAuthorizationService;
import com.finwatch.consent.domain.ConsentPurpose;
import com.finwatch.consent.domain.ConsentScope;
import com.finwatch.identity.application.FinwatchUserPrincipal;
import com.finwatch.providers.application.ProviderGateway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.server.ResponseStatusException;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;

import static com.finwatch.consent.domain.ConsentPurpose.FINANCIAL_DATA_ACCESS;
import static com.finwatch.consent.domain.ConsentPurpose.IDENTITY_VERIFICATION;
import static com.finwatch.consent.domain.ConsentScope.READ_ACCOUNTS;
import static com.finwatch.consent.domain.ConsentScope.READ_BALANCES;
import static com.finwatch.consent.domain.ConsentScope.READ_TRANSACTIONS;
import static com.finwatch.consent.domain.ConsentScope.VERIFY_IDENTITY;
import static com.finwatch.identity.infrastructure.JdbcIdentityRepository.bytes;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** The provider rows exist only in this test's throwaway database. No provider adapter exists anywhere. */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(properties = "finwatch.legal.privacy-version=policy-1")
@AutoConfigureMockMvc
class ConsentIntegrationTest {
    private static final String CONSENTS = "/api/v1/consents";
    private static final String BANK = "test-bank-data";
    private static final String OTHER_BANK = "test-other-data";
    private static final String IDENTITY = "test-identity";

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

    @Autowired
    private ConsentAuthorizationService authorization;

    @Autowired
    private ProviderGateway gateway;

    private FinwatchUserPrincipal owner;
    private FinwatchUserPrincipal other;

    @BeforeEach
    void createUsersAndProviders() {
        for (String[] provider : new String[][] {
                {BANK, "FINANCIAL_DATA"}, {OTHER_BANK, "FINANCIAL_DATA"}, {IDENTITY, "IDENTITY_VERIFICATION"}}) {
            jdbcTemplate.update("INSERT INTO integration_providers (code, name, kind, enabled, stage, sign_in_type, "
                    + "evidence_url, checked_on) VALUES (?, ?, ?, TRUE, 'PRODUCTION', 'BANK_PAGE', 'https://test', '2026-01-01') "
                    + "ON DUPLICATE KEY UPDATE enabled = TRUE", provider[0], provider[0], provider[1]);
            jdbcTemplate.update("INSERT INTO country_integration_providers (country_code, provider_code, enabled) "
                    + "VALUES ('GH', ?, TRUE) ON DUPLICATE KEY UPDATE enabled = TRUE", provider[0]);
        }
        owner = createUser("owner");
        other = createUser("other");
    }

    @Test
    void givesConsentForExactlyWhatWasAgreedAndRecordsIt() throws Exception {
        JsonNode consent = json(grant(owner, BANK, FINANCIAL_DATA_ACCESS, READ_ACCOUNTS, READ_BALANCES), 201);

        assertThat(consent.path("status").asText()).isEqualTo("ACTIVE");
        assertThat(consent.path("providerCode").asText()).isEqualTo(BANK);
        assertThat(consent.path("policyVersion").asText()).isEqualTo("policy-1");
        assertThat(texts(consent.path("scopes"))).containsExactlyInAnyOrder("READ_ACCOUNTS", "READ_BALANCES");
        assertThat(consent.path("revokedAt").isNull()).isTrue();
        UUID id = id(consent);
        assertThat(count("SELECT TIMESTAMPDIFF(DAY, granted_at, expires_at) FROM consents WHERE id = ?", bytes(id)))
                .isEqualTo(90);
        assertThat(events(id)).containsExactly("GRANTED");
        assertThat(jdbcTemplate.queryForObject("SELECT CONCAT(details ->> '$.provider', ' ', details ->> '$.purpose', "
                        + "' ', details ->> '$.policyVersion', ' ', JSON_LENGTH(details, '$.scopes'), ' ', "
                        + "actor_id = ?) FROM consent_events WHERE consent_id = ?",
                String.class, bytes(owner.userId()), bytes(id)))
                .isEqualTo(BANK + " FINANCIAL_DATA_ACCESS policy-1 2 1");
    }

    @Test
    void listsAndReadsConsentsNewestFirst() throws Exception {
        UUID first = id(json(grant(owner, BANK, FINANCIAL_DATA_ACCESS, READ_ACCOUNTS), 201));
        UUID second = id(json(grant(owner, IDENTITY, IDENTITY_VERIFICATION, VERIFY_IDENTITY), 201));
        json(revoke(owner, first), 200);

        assertThat(json(read(owner, ""), 200).findValuesAsText("id"))
                .containsExactly(second.toString(), first.toString());
        assertThat(json(read(owner, "?activeOnly=true"), 200).findValuesAsText("id"))
                .containsExactly(second.toString());
        assertThat(json(read(owner, "/" + first), 200).path("status").asText()).isEqualTo("REVOKED");
        json(read(owner, "/" + UUID.randomUUID()), 404);

        JsonNode purposes = json(read(owner, "/purposes"), 200);
        assertThat(purposes.path("policyVersion").asText()).isEqualTo("policy-1");
        assertThat(purposes.path("purposes").findValuesAsText("purpose"))
                .containsExactly("IDENTITY_VERIFICATION", "FINANCIAL_DATA_ACCESS");
    }

    @Test
    void revokingStopsTheNextUseKeepsTheHistoryAndHappensOnce() throws Exception {
        UUID id = id(json(grant(owner, BANK, FINANCIAL_DATA_ACCESS, READ_ACCOUNTS), 201));
        assertThat(allowed(owner, BANK, FINANCIAL_DATA_ACCESS, READ_ACCOUNTS)).isTrue();

        JsonNode revoked = json(revoke(owner, id), 200);
        assertThat(json(revoke(owner, id), 200)).isEqualTo(revoked);

        assertThat(revoked.path("status").asText()).isEqualTo("REVOKED");
        assertThat(revoked.path("revokedAt").isNull()).isFalse();
        assertThat(allowed(owner, BANK, FINANCIAL_DATA_ACCESS, READ_ACCOUNTS)).isFalse();
        assertThat(events(id)).containsExactly("GRANTED", "REVOKED");

        UUID renewed = id(json(grant(owner, BANK, FINANCIAL_DATA_ACCESS, READ_TRANSACTIONS), 201));
        assertThat(renewed).isNotEqualTo(id);
        assertThat(allowed(owner, BANK, FINANCIAL_DATA_ACCESS, READ_TRANSACTIONS)).isTrue();
        assertThat(allowed(owner, BANK, FINANCIAL_DATA_ACCESS, READ_ACCOUNTS)).isFalse();
        assertThat(count("SELECT COUNT(*) FROM consents WHERE user_id = ?", bytes(owner.userId()))).isEqualTo(2);
    }

    @Test
    void anExpiredConsentIsRefusedShownAsExpiredAndCanBeGivenAgain() throws Exception {
        UUID id = insertConsent(owner, BANK, "FINANCIAL_DATA_ACCESS", "READ_ACCOUNTS",
                "CURRENT_TIMESTAMP(6) - INTERVAL 2 DAY", "CURRENT_TIMESTAMP(6) - INTERVAL 1 SECOND");

        assertThat(allowed(owner, BANK, FINANCIAL_DATA_ACCESS, READ_ACCOUNTS)).isFalse();
        assertThat(json(read(owner, "/" + id), 200).path("status").asText()).isEqualTo("EXPIRED");
        assertThat(json(read(owner, "?activeOnly=true"), 200)).isEmpty();

        json(grant(owner, BANK, FINANCIAL_DATA_ACCESS, READ_ACCOUNTS), 201);
        assertThat(allowed(owner, BANK, FINANCIAL_DATA_ACCESS, READ_ACCOUNTS)).isTrue();
        assertThat(events(id)).containsExactly("EXPIRED", "GRANTED");
    }

    @Test
    void oneConsentNeverAllowsAnythingElse() throws Exception {
        json(grant(owner, BANK, FINANCIAL_DATA_ACCESS, READ_ACCOUNTS), 201);
        json(grant(owner, IDENTITY, IDENTITY_VERIFICATION, VERIFY_IDENTITY), 201);

        AuthorizedAccess access = authorization.authorize(owner, BANK, null, FINANCIAL_DATA_ACCESS, READ_ACCOUNTS);
        assertThat(access.tenantId()).isEqualTo(owner.tenantId());
        assertThat(access.userId()).isEqualTo(owner.userId());
        assertThat(allowed(owner, IDENTITY, IDENTITY_VERIFICATION, VERIFY_IDENTITY)).isTrue();

        assertThat(allowed(owner, BANK, FINANCIAL_DATA_ACCESS, READ_BALANCES)).isFalse();
        assertThat(allowed(owner, OTHER_BANK, FINANCIAL_DATA_ACCESS, READ_ACCOUNTS)).isFalse();
        assertThat(allowed(owner, IDENTITY, FINANCIAL_DATA_ACCESS, READ_ACCOUNTS)).isFalse();
        assertThat(allowed(owner, IDENTITY, IDENTITY_VERIFICATION, READ_ACCOUNTS)).isFalse();
        assertThat(allowed(owner, BANK, IDENTITY_VERIFICATION, VERIFY_IDENTITY)).isFalse();
        assertThat(allowed(null, BANK, FINANCIAL_DATA_ACCESS, READ_ACCOUNTS)).isFalse();
    }

    @Test
    void refusesScopesPurposesProvidersAndPoliciesThatDoNotFit() throws Exception {
        json(grant(owner, BANK, FINANCIAL_DATA_ACCESS, VERIFY_IDENTITY), 400);
        json(grant(owner, BANK, FINANCIAL_DATA_ACCESS, READ_ACCOUNTS, VERIFY_IDENTITY), 400);
        json(grant(owner, IDENTITY, IDENTITY_VERIFICATION, READ_BALANCES), 400);
        json(grant(owner, BANK, FINANCIAL_DATA_ACCESS), 400);
        json(send(owner, body(BANK, "MOVE_MONEY", "\"READ_ACCOUNTS\"", "policy-1")), 400);
        json(send(owner, body(BANK, "FINANCIAL_DATA_ACCESS", "\"MOVE_MONEY\"", "policy-1")), 400);
        json(send(owner, body(BANK, "FINANCIAL_DATA_ACCESS", "null", "policy-1")), 400);
        json(send(owner, body(BANK, "FINANCIAL_DATA_ACCESS", "\"READ_ACCOUNTS\"", "policy-0")), 409);
        json(send(owner, body("unknown", "FINANCIAL_DATA_ACCESS", "\"READ_ACCOUNTS\"", "policy-1")), 409);
        json(grant(owner, IDENTITY, FINANCIAL_DATA_ACCESS, READ_ACCOUNTS), 409);

        assertThat(count("SELECT COUNT(*) FROM consents WHERE user_id = ?", bytes(owner.userId()))).isZero();
    }

    @Test
    void aProviderMustBeOfferedInThePersonsCountryToGiveAndToUseConsent() throws Exception {
        json(grant(owner, BANK, FINANCIAL_DATA_ACCESS, READ_ACCOUNTS), 201);

        jdbcTemplate.update("UPDATE users SET country_code = 'NG' WHERE id = ?", bytes(owner.userId()));
        assertThat(allowed(owner, BANK, FINANCIAL_DATA_ACCESS, READ_ACCOUNTS)).isFalse();
        json(grant(owner, OTHER_BANK, FINANCIAL_DATA_ACCESS, READ_ACCOUNTS), 409);
        jdbcTemplate.update("UPDATE users SET country_code = NULL WHERE id = ?", bytes(owner.userId()));
        json(grant(owner, OTHER_BANK, FINANCIAL_DATA_ACCESS, READ_ACCOUNTS), 409);
        jdbcTemplate.update("UPDATE users SET country_code = 'GH' WHERE id = ?", bytes(owner.userId()));
        assertThat(allowed(owner, BANK, FINANCIAL_DATA_ACCESS, READ_ACCOUNTS)).isTrue();

        jdbcTemplate.update("UPDATE integration_providers SET enabled = FALSE WHERE code = ?", BANK);
        assertThat(allowed(owner, BANK, FINANCIAL_DATA_ACCESS, READ_ACCOUNTS)).isFalse();
    }

    @Test
    void suspendingThePersonMembershipOrWorkspaceStopsAccess() throws Exception {
        json(grant(owner, BANK, FINANCIAL_DATA_ACCESS, READ_ACCOUNTS), 201);

        for (String[] change : new String[][] {
                {"UPDATE users SET status = ? WHERE id = ?", "DISABLED", "user"},
                {"UPDATE tenant_memberships SET status = ? WHERE user_id = ?", "SUSPENDED", "user"},
                {"UPDATE tenants SET status = ? WHERE id = ?", "SUSPENDED", "tenant"}}) {
            byte[] id = bytes(change[2].equals("user") ? owner.userId() : owner.tenantId());
            jdbcTemplate.update(change[0], change[1], id);
            assertThat(allowed(owner, BANK, FINANCIAL_DATA_ACCESS, READ_ACCOUNTS)).as(change[0]).isFalse();
            jdbcTemplate.update(change[0], "ACTIVE", id);
        }
        assertThat(allowed(owner, BANK, FINANCIAL_DATA_ACCESS, READ_ACCOUNTS)).isTrue();
    }

    @Test
    void requiresASessionAndACsrfToken() throws Exception {
        for (String path : List.of("", "/purposes", "/" + UUID.randomUUID())) {
            assertThat(status(get(CONSENTS + path))).as(path).isEqualTo(401);
        }
        String body = body(BANK, "FINANCIAL_DATA_ACCESS", "\"READ_ACCOUNTS\"", "policy-1");
        assertThat(status(post(CONSENTS).with(csrf()).contentType(APPLICATION_JSON).content(body))).isEqualTo(401);
        assertThat(status(post(CONSENTS).with(user(owner)).contentType(APPLICATION_JSON).content(body))).isEqualTo(403);
        assertThat(status(post(CONSENTS + "/" + UUID.randomUUID() + "/revocation").with(user(owner)))).isEqualTo(403);
    }

    @Test
    void anotherPersonCannotSeeRevokeOrUseAConsent() throws Exception {
        UUID id = id(json(grant(owner, BANK, FINANCIAL_DATA_ACCESS, READ_ACCOUNTS), 201));

        json(read(other, "/" + id), 404);
        json(revoke(other, id), 404);
        assertThat(json(read(other, ""), 200)).isEmpty();
        assertThat(allowed(other, BANK, FINANCIAL_DATA_ACCESS, READ_ACCOUNTS)).isFalse();

        // Mixed identities: right person in the wrong workspace, and a colleague in the right one.
        assertThat(allowed(as(owner, other.tenantId()), BANK, FINANCIAL_DATA_ACCESS, READ_ACCOUNTS)).isFalse();
        addMember(owner.tenantId(), other.userId());
        FinwatchUserPrincipal colleague = as(other, owner.tenantId());
        json(read(colleague, "/" + id), 404);
        json(revoke(colleague, id), 404);
        assertThat(allowed(colleague, BANK, FINANCIAL_DATA_ACCESS, READ_ACCOUNTS)).isFalse();

        assertThat(allowed(owner, BANK, FINANCIAL_DATA_ACCESS, READ_ACCOUNTS)).isTrue();
    }

    @Test
    void identifiersInTheRequestAreIgnored() throws Exception {
        String body = body(BANK, "FINANCIAL_DATA_ACCESS", "\"READ_ACCOUNTS\"", "policy-1").replaceFirst("\\{",
                "{\"tenantId\":\"" + other.tenantId() + "\",\"userId\":\"" + other.userId() + "\",");
        json(send(owner, body), 201);

        assertThat(count("SELECT COUNT(*) FROM consents WHERE user_id = ?", bytes(owner.userId()))).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM consents WHERE user_id = ?", bytes(other.userId()))).isZero();
        json(grant(as(owner, other.tenantId()), OTHER_BANK, FINANCIAL_DATA_ACCESS, READ_ACCOUNTS), 403);
    }

    @Test
    void simultaneousRequestsLeaveOneActiveConsentAndOneRevocation() throws Exception {
        List<Integer> grants = together(8, () -> grant(owner, BANK, FINANCIAL_DATA_ACCESS, READ_ACCOUNTS).getStatus());
        assertThat(grants).containsOnly(201, 409).containsOnlyOnce(201);
        UUID id = id(json(read(owner, "?activeOnly=true"), 200).get(0));

        assertThat(together(8, () -> revoke(owner, id).getStatus())).containsOnly(200);
        assertThat(events(id)).containsExactly("GRANTED", "REVOKED");

        // Whichever order these land in, history must agree with the final state.
        UUID next = id(json(grant(owner, BANK, FINANCIAL_DATA_ACCESS, READ_ACCOUNTS), 201));
        AtomicBoolean revokeNext = new AtomicBoolean();
        List<Integer> mixed = together(8, () -> revokeNext.getAndSet(!revokeNext.get())
                ? revoke(owner, next).getStatus()
                : grant(owner, BANK, FINANCIAL_DATA_ACCESS, READ_ACCOUNTS).getStatus());
        assertThat(mixed).allMatch(status -> status == 200 || status == 201 || status == 409);
        assertThat(count("SELECT COUNT(*) FROM consents WHERE user_id = ? AND status = 'ACTIVE'",
                bytes(owner.userId()))).isLessThanOrEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM consents c WHERE c.user_id = ? AND (SELECT COUNT(*) FROM consent_events e "
                + "WHERE e.consent_id = c.id) <> IF(c.status = 'ACTIVE', 1, 2)", bytes(owner.userId()))).isZero();
    }

    @Test
    void theDatabaseRefusesChangesToWhatWasAgreed() throws Exception {
        UUID id = id(json(grant(owner, BANK, FINANCIAL_DATA_ACCESS, READ_ACCOUNTS), 201));
        for (String change : List.of(
                "UPDATE consents SET expires_at = expires_at + INTERVAL 1 YEAR WHERE id = ?",
                "UPDATE consents SET purpose = 'IDENTITY_VERIFICATION' WHERE id = ?",
                "UPDATE consents SET status = 'EXPIRED' WHERE id = ?",
                "UPDATE consents SET status = 'REVOKED' WHERE id = ?",
                "DELETE FROM consents WHERE id = ?",
                "UPDATE consent_scopes SET scope = 'READ_BALANCES' WHERE consent_id = ?",
                "DELETE FROM consent_scopes WHERE consent_id = ?",
                "UPDATE consent_events SET event_type = 'REVOKED' WHERE consent_id = ?",
                "DELETE FROM consent_events WHERE consent_id = ?")) {
            assertThatThrownBy(() -> jdbcTemplate.update(change, bytes(id)))
                    .as(change).isInstanceOf(DataAccessException.class);
        }
        refuses("INSERT INTO consent_scopes (tenant_id, consent_id, scope) VALUES (?, ?, 'READ_BALANCES')",
                bytes(owner.tenantId()), bytes(id));

        json(revoke(owner, id), 200);
        refuses("UPDATE consents SET status = 'ACTIVE', revoked_at = NULL WHERE id = ?", bytes(id));
        assertThat(allowed(owner, BANK, FINANCIAL_DATA_ACCESS, READ_ACCOUNTS)).isFalse();
    }

    @Test
    void theDatabaseRefusesImpossibleConsents() {
        String now = "CURRENT_TIMESTAMP(6)";
        String later = now + " + INTERVAL 1 DAY";
        insertConsent(owner, BANK, "FINANCIAL_DATA_ACCESS", "READ_ACCOUNTS", now, later);

        refusesConsent(owner, BANK, "FINANCIAL_DATA_ACCESS", "READ_ACCOUNTS", now, later);
        refusesConsent(owner, OTHER_BANK, "FINANCIAL_DATA_ACCESS", "VERIFY_IDENTITY", now, later);
        refusesConsent(owner, OTHER_BANK, "FINANCIAL_DATA_ACCESS", "MOVE_MONEY", now, later);
        refusesConsent(owner, OTHER_BANK, "MOVE_MONEY", "READ_ACCOUNTS", now, later);
        refusesConsent(owner, OTHER_BANK, "FINANCIAL_DATA_ACCESS", "READ_ACCOUNTS", now, now);
        refusesConsent(owner, "unknown", "FINANCIAL_DATA_ACCESS", "READ_ACCOUNTS", now, later);
        refusesConsent(as(owner, other.tenantId()), BANK, "FINANCIAL_DATA_ACCESS", "READ_ACCOUNTS", now, later);
    }

    @Test
    void theGatewayChecksConsentBeforeLookingForAProvider() throws Exception {
        AtomicBoolean called = new AtomicBoolean();
        assertThatThrownBy(() -> gateway.readFinancialData(owner, BANK, null, READ_ACCOUNTS, (provider, access) -> {
            called.set(true);
            return null;
        })).isInstanceOfSatisfying(ResponseStatusException.class,
                exception -> assertThat(exception.getStatusCode().value()).isEqualTo(403));

        // With consent it gets further, and stops because FINWATCH has no provider adapters.
        json(grant(owner, BANK, FINANCIAL_DATA_ACCESS, READ_ACCOUNTS), 201);
        assertThatThrownBy(() -> gateway.readFinancialData(owner, BANK, null, READ_ACCOUNTS, (provider, access) -> {
            called.set(true);
            return null;
        })).isInstanceOfSatisfying(ResponseStatusException.class,
                exception -> assertThat(exception.getStatusCode().value()).isEqualTo(503));
        assertThat(called).isFalse();
    }

    private boolean allowed(
            FinwatchUserPrincipal principal, String provider, ConsentPurpose purpose, ConsentScope scope) {
        try {
            return authorization.authorize(principal, provider, null, purpose, scope) != null;
        } catch (ResponseStatusException exception) {
            assertThat(exception.getStatusCode().value()).isEqualTo(principal == null ? 401 : 403);
            return false;
        }
    }

    private void refuses(String sql, Object... parameters) {
        assertThatThrownBy(() -> jdbcTemplate.update(sql, parameters)).isInstanceOf(DataAccessException.class);
    }

    private void refusesConsent(
            FinwatchUserPrincipal principal, String provider, String purpose, String scope, String from, String to) {
        assertThatThrownBy(() -> insertConsent(principal, provider, purpose, scope, from, to))
                .as(provider + " " + purpose + " " + scope).isInstanceOf(DataAccessException.class);
    }

    private UUID insertConsent(
            FinwatchUserPrincipal principal, String provider, String purpose, String scope, String from, String to) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("INSERT INTO consents (id, tenant_id, user_id, provider_code, purpose, policy_version, "
                        + "granted_at, expires_at) VALUES (?, ?, ?, ?, ?, 'policy-1', " + from + ", " + to + ")",
                bytes(id), bytes(principal.tenantId()), bytes(principal.userId()), provider, purpose);
        jdbcTemplate.update("INSERT INTO consent_scopes (tenant_id, consent_id, scope) VALUES (?, ?, ?)",
                bytes(principal.tenantId()), bytes(id), scope);
        jdbcTemplate.update("INSERT INTO consent_events (id, tenant_id, consent_id, actor_id, event_type, details) "
                        + "VALUES (?, ?, ?, ?, 'GRANTED', '{}')",
                bytes(UUID.randomUUID()), bytes(principal.tenantId()), bytes(id), bytes(principal.userId()));
        return id;
    }

    private static List<Integer> together(int times, Callable<Integer> request) throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        try (var workers = Executors.newFixedThreadPool(times)) {
            List<Future<Integer>> results = new ArrayList<>();
            for (int index = 0; index < times; index++) {
                results.add(workers.submit(() -> {
                    start.await();
                    return request.call();
                }));
            }
            start.countDown();
            List<Integer> statuses = new ArrayList<>();
            for (Future<Integer> result : results) {
                statuses.add(result.get());
            }
            return statuses;
        }
    }

    private MockHttpServletResponse grant(
            FinwatchUserPrincipal principal, String provider, ConsentPurpose purpose, ConsentScope... scopes)
            throws Exception {
        return send(principal, body(provider, purpose.name(),
                String.join(",", java.util.Arrays.stream(scopes).map(scope -> "\"" + scope + "\"").toList()), "policy-1"));
    }

    private static String body(String provider, String purpose, String scopes, String policy) {
        return "{\"providerCode\":\"" + provider + "\",\"purpose\":\"" + purpose + "\",\"scopes\":[" + scopes
                + "],\"policyVersion\":\"" + policy + "\"}";
    }

    private MockHttpServletResponse send(FinwatchUserPrincipal principal, String body) throws Exception {
        return mockMvc.perform(post(CONSENTS).with(user(principal)).with(csrf())
                .contentType(APPLICATION_JSON).content(body)).andReturn().getResponse();
    }

    private MockHttpServletResponse revoke(FinwatchUserPrincipal principal, UUID id) throws Exception {
        return mockMvc.perform(post(CONSENTS + "/" + id + "/revocation").with(user(principal)).with(csrf()))
                .andReturn().getResponse();
    }

    private MockHttpServletResponse read(FinwatchUserPrincipal principal, String path) throws Exception {
        return mockMvc.perform(get(CONSENTS + path).with(user(principal))).andReturn().getResponse();
    }

    private int status(MockHttpServletRequestBuilder request) throws Exception {
        return mockMvc.perform(request).andReturn().getResponse().getStatus();
    }

    private JsonNode json(MockHttpServletResponse response, int expected) throws Exception {
        assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(expected);
        return objectMapper.readTree(response.getContentAsString());
    }

    private static UUID id(JsonNode consent) {
        return UUID.fromString(consent.path("id").asText());
    }

    private static List<String> texts(JsonNode array) {
        List<String> values = new ArrayList<>();
        array.forEach(value -> values.add(value.asText()));
        return values;
    }

    private List<String> events(UUID consentId) {
        return jdbcTemplate.queryForList("SELECT event_type FROM consent_events WHERE consent_id = ? ORDER BY event_type",
                String.class, bytes(consentId));
    }

    private long count(String sql, Object... parameters) {
        Long value = jdbcTemplate.queryForObject(sql, Long.class, parameters);
        return value == null ? 0 : value;
    }

    private static FinwatchUserPrincipal as(FinwatchUserPrincipal person, UUID tenantId) {
        return new FinwatchUserPrincipal(person.userId(), tenantId, person.email(), person.displayName(),
                "test-hash", "MEMBER", 0, true);
    }

    private void addMember(UUID tenantId, UUID userId) {
        jdbcTemplate.update("INSERT INTO tenant_memberships (id, tenant_id, user_id, role, status) "
                + "VALUES (?, ?, ?, 'MEMBER', 'ACTIVE')", bytes(UUID.randomUUID()), bytes(tenantId), bytes(userId));
    }

    private FinwatchUserPrincipal createUser(String name) {
        UUID tenantId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        String email = name + "-" + userId + "@example.test";
        jdbcTemplate.update("INSERT INTO tenants (id, name, status, tenant_type) VALUES (?, ?, 'ACTIVE', 'PERSONAL')",
                bytes(tenantId), name);
        jdbcTemplate.update("INSERT INTO users (id, email, display_name, password_hash, status, country_code) "
                + "VALUES (?, ?, ?, 'test-hash', 'ACTIVE', 'GH')", bytes(userId), email, name);
        addMember(tenantId, userId);
        return new FinwatchUserPrincipal(userId, tenantId, email, name, "test-hash", "OWNER", 0, true);
    }
}
