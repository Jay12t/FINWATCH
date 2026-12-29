package com.finwatch;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.finwatch.account.domain.AccountType;
import com.finwatch.consent.application.AuthorizedAccess;
import com.finwatch.consent.domain.ConsentScope;
import com.finwatch.identity.application.FinwatchUserPrincipal;
import com.finwatch.providers.application.FinancialDataProvider;
import com.finwatch.providers.application.ProviderException;
import com.finwatch.providers.application.ProviderException.Problem;
import com.finwatch.providers.application.ProviderGrant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.util.UriComponentsBuilder;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.net.URI;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static com.finwatch.identity.infrastructure.JdbcIdentityRepository.bytes;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/** The bank below exists only in this test's memory and throwaway database. */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(properties = {
        "finwatch.legal.privacy-version=policy-1",
        "finwatch.frontend-url=https://finwatch.test",
        "finwatch.provider-token-keys=test:MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY="})
@AutoConfigureMockMvc
class ConnectionIntegrationTest {
    private static final String CONNECTIONS = "/api/v1/connections";
    private static final String PASSWORD = "correct-horse-battery";
    private static final String ALL = "\"READ_ACCOUNTS\",\"READ_BALANCES\",\"READ_TRANSACTIONS\"";
    private static final LocalDate TODAY = LocalDate.now(ZoneOffset.UTC);

    @Container
    private static final MySQLContainer<?> MYSQL =
            new MySQLContainer<>("mysql:8.4").withCommand("--log-bin-trust-function-creators=1");

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", MYSQL::getJdbcUrl);
        registry.add("spring.datasource.username", MYSQL::getUsername);
        registry.add("spring.datasource.password", MYSQL::getPassword);
    }

    @TestConfiguration
    static class Providers {
        @Bean
        TestBank testBank() {
            return new TestBank();
        }
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private TestBank bank;

    @Autowired
    private com.finwatch.connection.application.ConnectionGrants grants;

    private FinwatchUserPrincipal owner;
    private FinwatchUserPrincipal other;

    @BeforeEach
    void start() {
        jdbcTemplate.update("INSERT IGNORE INTO integration_providers (code, name, kind, enabled, stage, sign_in_type, "
                + "evidence_url, checked_on) VALUES ('testbank', 'Test Bank', 'FINANCIAL_DATA', TRUE, 'PRODUCTION', "
                + "'BANK_PAGE', 'https://test', '2026-01-01')");
        jdbcTemplate.update("INSERT IGNORE INTO country_integration_providers (country_code, provider_code, enabled) "
                + "VALUES ('GH', 'testbank', TRUE)");
        jdbcTemplate.update("INSERT IGNORE INTO country_institutions (country_code, kind, name, code) "
                + "VALUES ('GH', 'BANK', 'Test Bank', 'test-bank')");
        jdbcTemplate.update("INSERT IGNORE INTO provider_institutions (provider_code, country_code, institution_code, "
                + "stage, evidence_url, checked_on) VALUES ('testbank', 'GH', 'test-bank', 'PRODUCTION', 'https://test', "
                + "'2026-01-01')");
        jdbcTemplate.update("UPDATE integration_providers SET enabled = TRUE WHERE code = 'testbank'");
        bank.reset();
        owner = createUser("owner");
        other = createUser("other");
    }

    @Test
    void noRealInstitutionIsOfferedForConnection() throws Exception {
        JsonNode institutions = json(send(owner, get(CONNECTIONS + "/institutions"), null), 200);
        Map<String, String> statuses = new java.util.HashMap<>();
        institutions.forEach(item -> statuses.put(item.path("name").asText(), item.path("status").asText()));

        assertThat(statuses).containsEntry("Test Bank", "ACTIVE").containsEntry("Ecobank Ghana", "SANDBOX_AVAILABLE");
        for (String name : List.of("GCB Bank", "Absa Bank Ghana", "Stanbic Bank Ghana", "Fidelity Bank Ghana",
                "Access Bank Ghana", "CalBank", "Republic Bank Ghana", "Zenith Bank Ghana", "Consolidated Bank Ghana",
                "MTN MoMo", "Telecel Cash", "AirtelTigo Money (AT Money)")) {
            assertThat(statuses).as(name).containsEntry(name, "REGISTERED");
        }
        assertThat(count("SELECT COUNT(*) FROM country_institutions WHERE integration_status = 'ACTIVE'")).isZero();
        assertThat(count("SELECT COUNT(*) FROM provider_institutions WHERE institution_code <> 'test-bank'")).isZero();

        json(send(owner, post(CONNECTIONS), startBody("ecobank-ghana", ALL)), 409);
        json(send(owner, post(CONNECTIONS), startBody("gcb-bank", ALL)), 409);
        json(send(owner, post(CONNECTIONS), startBody("no-such-bank", ALL)), 404);
        assertThat(count("SELECT COUNT(*) FROM consents WHERE user_id = ?", bytes(owner.userId()))).isZero();
    }

    @Test
    void anInstitutionIsActiveOnlyWhenEveryPartIsInPlace() throws Exception {
        assertThat(testBankStatus()).isEqualTo("ACTIVE");
        bank.ready = false;
        assertThat(testBankStatus()).isEqualTo("TEMPORARILY_UNAVAILABLE");
        json(send(owner, post(CONNECTIONS), startBody("test-bank", ALL)), 409);
        bank.ready = true;
        jdbcTemplate.update("UPDATE integration_providers SET enabled = FALSE WHERE code = 'testbank'");
        assertThat(testBankStatus()).isEqualTo("TEMPORARILY_UNAVAILABLE");
        assertThatThrownBy(() -> jdbcTemplate.update(
                "UPDATE country_institutions SET integration_status = 'ACTIVE' WHERE code = 'gcb-bank'"))
                .isInstanceOf(DataAccessException.class);
    }

    @Test
    void connectsChoosesAndRecordsRealData() throws Exception {
        bank.transactions.addAll(List.of(
                transaction("t1", "-20.50", 3, "Shop", "R-1"),
                transaction("t2", "100", 2, "Salary", null),
                new FinancialDataProvider.ProviderTransaction(
                        "t3", new BigDecimal("-5"), "GHS", TODAY, "Not final", null, true)));

        JsonNode connection = connect(owner, ALL);
        assertThat(connection.path("status").asText()).isEqualTo("ACTIVE");
        assertThat(connection.path("lastError").isNull()).isTrue();
        JsonNode account = connection.path("accounts").get(0);
        assertThat(connection.path("accounts")).hasSize(1);
        assertThat(account.path("accountNumberLast4").asText()).isEqualTo("6789");
        assertThat(account.path("financialAccountId").isNull()).isTrue();
        // Nothing is tracked, and no balance is read, before the person chooses.
        assertThat(count("SELECT COUNT(*) FROM financial_accounts WHERE tenant_id = ?", bytes(owner.tenantId()))).isZero();
        assertThat(bank.calls).doesNotContain("balance", "transactions");

        JsonNode chosen = choose(owner, connection).path("accounts").get(0);
        assertThat(chosen.path("reportedBalance").asText()).isEqualTo("500.25");
        assertThat(chosen.path("availableBalance").asText()).isEqualTo("480");
        assertThat(balance(owner)).isEqualByComparingTo("500.25");
        assertThat(descriptions(owner)).containsExactlyInAnyOrder("Shop · Ref R-1", "Salary");
        assertThat(jdbcTemplate.queryForObject("SELECT provider_name FROM financial_accounts WHERE tenant_id = ?",
                String.class, bytes(owner.tenantId()))).isEqualTo("Test Bank");
        assertThat(count("SELECT COUNT(*) FROM v_ledger_balance_reconciliation WHERE difference <> 0")).isZero();
        assertThat(events(owner)).containsSubsequence("STARTED", "AUTHORIZED", "ACCOUNTS_RECEIVED", "ACCOUNTS_CHOSEN",
                "ACCOUNTS_RECEIVED", "DATA_RECEIVED");
    }

    @Test
    void readingAgainAddsOnlyWhatIsNewAndNeverTheBankBalance() throws Exception {
        bank.transactions.add(transaction("t1", "-20", 3, "Shop", null));
        // Two real, equal purchases without any ID stay two.
        bank.transactions.add(transaction(null, "-3", 2, "Bus", null));
        bank.transactions.add(transaction(null, "-3", 2, "Bus", null));
        JsonNode connection = choose(owner, connect(owner, ALL));
        assertThat(descriptions(owner)).containsExactlyInAnyOrder("Shop", "Bus", "Bus");

        bank.transactions.add(transaction("t2", "40", 0, "Refund", null));
        bank.balance = new BigDecimal("600");
        for (int time = 0; time < 2; time++) {
            old(connection);
            connection = json(send(owner, post(path(connection) + "/update"), null), 200);
        }
        assertThat(descriptions(owner)).containsExactlyInAnyOrder("Shop", "Bus", "Bus", "Refund");
        // 500.25 + 40. The bank's 600 is shown beside it and changes nothing.
        assertThat(balance(owner)).isEqualByComparingTo("540.25");
        assertThat(connection.path("accounts").get(0).path("reportedBalance").asText()).isEqualTo("600");

        bank.calls.clear();
        json(send(owner, post(path(connection) + "/update"), null), 200);
        assertThat(bank.calls).as("asked again within a minute").isEmpty();
    }

    @Test
    void readsOnlyWhatWasAllowed() throws Exception {
        bank.transactions.add(transaction("t1", "-20", 3, "Shop", null));
        JsonNode connection = choose(owner, connect(owner, "\"READ_ACCOUNTS\",\"READ_BALANCES\""));
        assertThat(bank.calls).contains("balance").doesNotContain("transactions");
        assertThat(descriptions(owner)).isEmpty();
        assertThat(connection.path("scopes")).hasSize(2);

        json(send(owner, post(CONNECTIONS), startBody("test-bank", "\"READ_BALANCES\"")), 400);
        json(send(owner, post(CONNECTIONS), startBody("test-bank", "\"VERIFY_IDENTITY\"")), 400);
        json(send(owner, post(CONNECTIONS), startBody("test-bank", ALL).replace("policy-1", "policy-0")), 409);
    }

    @Test
    void anApprovalWorksOnceAndOnlyForThePersonWhoStarted() throws Exception {
        String state = state(begin(owner, ALL));

        json(finish(other, state, "code"), 409);
        json(finish(owner, state + "x", "code"), 409);
        json(finish(owner, state, "code"), 200);
        json(finish(owner, state, "code"), 409);
        assertThat(bank.calls.stream().filter("authorize"::equals)).hasSize(1);
        // The bank received the secret that belongs to the challenge it was shown.
        assertThat(bank.verified).isTrue();
        assertThat(count("SELECT COUNT(*) FROM provider_authorization_attempts WHERE tenant_id = ?",
                bytes(owner.tenantId()))).isZero();
        json(send(owner, post(CONNECTIONS), startBody("test-bank", ALL)), 409);
    }

    @Test
    void aLateAnswerAndAnOlderVisitAreRefused() throws Exception {
        String first = state(begin(owner, ALL));
        String second = state(begin(owner, ALL));
        json(finish(owner, first, "code"), 409);
        jdbcTemplate.update("UPDATE provider_authorization_attempts SET expires_at = NOW(6) - INTERVAL 1 SECOND "
                + "WHERE tenant_id = ?", bytes(owner.tenantId()));
        json(finish(owner, second, "code"), 409);
        assertThat(bank.calls).doesNotContain("authorize");
    }

    @Test
    void refusingAtTheBankOrABankProblemLeavesNothingConnected() throws Exception {
        json(finish(owner, state(begin(owner, ALL)), null), 409);
        assertNothingConnected();

        bank.problem = Problem.UNAVAILABLE;
        json(finish(owner, state(begin(owner, ALL)), "code"), 502);
        assertNothingConnected();
        assertThat(events(owner)).contains("REFUSED", "FAILED", "DISCONNECTED");
    }

    @Test
    void tokensAndAccountNumbersAreStoredEncryptedAndNeverReturned() throws Exception {
        JsonNode connection = choose(owner, connect(owner, ALL));
        String sealed = jdbcTemplate.queryForObject("SELECT sealed_grant FROM provider_connection_secrets "
                + "WHERE tenant_id = ?", String.class, bytes(owner.tenantId()));
        String account = jdbcTemplate.queryForObject("SELECT sealed_provider_id FROM linked_accounts WHERE tenant_id = ?",
                String.class, bytes(owner.tenantId()));

        assertThat(sealed).startsWith("test:").doesNotContain("access-", "refresh-");
        assertThat(account).startsWith("test:").doesNotContain("0123456789");
        assertThat(connection.toString()).doesNotContain("access-", "refresh-", "0123456789");
        String history = String.join(" ", jdbcTemplate.queryForList("SELECT CAST(details AS CHAR) "
                + "FROM provider_connection_events WHERE tenant_id = ?", String.class, bytes(owner.tenantId())));
        assertThat(history).doesNotContain("access-", "refresh-", "0123456789", "500.25");
    }

    @Test
    void renewsAnEndingTokenAndAsksThePersonAgainWhenTheBankSaysSo() throws Exception {
        bank.tokenSeconds = 30;
        JsonNode connection = connect(owner, ALL);
        assertThat(connection.path("status").asText()).isEqualTo("ACTIVE");
        assertThat(bank.calls).contains("refresh");
        assertThat(events(owner)).contains("TOKEN_REFRESHED");

        connection = choose(owner, connection);
        bank.problem = Problem.AUTHORIZATION_ENDED;
        old(connection);
        connection = json(send(owner, post(path(connection) + "/update"), null), 200);
        assertThat(connection.path("status").asText()).isEqualTo("NEEDS_RECONNECTING");
        assertThat(connection.path("lastError").asText()).isEqualTo("AUTHORIZATION_ENDED");
        assertThat(secrets()).isZero();

        // Approving again continues with the same account instead of adding a second one.
        bank.problem = null;
        bank.tokenSeconds = 3600;
        JsonNode again = connect(owner, ALL);
        assertThat(again.path("id")).isEqualTo(connection.path("id"));
        assertThat(again.path("accounts").get(0).path("financialAccountId"))
                .isEqualTo(connection.path("accounts").get(0).path("financialAccountId"));
        assertThat(count("SELECT COUNT(*) FROM financial_accounts WHERE tenant_id = ?", bytes(owner.tenantId())))
                .isEqualTo(1);
    }

    @Test
    void aBankProblemIsShownAndChangesNoRecords() throws Exception {
        JsonNode connection = choose(owner, connect(owner, ALL));
        bank.transactions.add(transaction("t9", "-9", 1, "Later", null));
        bank.problem = Problem.UNAVAILABLE;
        old(connection);
        connection = json(send(owner, post(path(connection) + "/update"), null), 200);
        assertThat(connection.path("lastError").asText()).isEqualTo("UNAVAILABLE");
        assertThat(connection.path("status").asText()).isEqualTo("ACTIVE");
        assertThat(connection.path("lastSyncedAt").isNull()).isFalse();
        assertThat(balance(owner)).isEqualByComparingTo("500.25");

        bank.problem = null;
        connection = json(send(owner, post(path(connection) + "/update"), null), 200);
        assertThat(connection.path("lastError").isNull()).isTrue();
        assertThat(descriptions(owner)).containsExactly("Later");
    }

    @Test
    void oneUnusableAmountStopsTheWholeUpdate() throws Exception {
        JsonNode connection = connect(owner, ALL);
        bank.transactions.add(transaction("t1", "-20", 3, "Shop", null));
        bank.transactions.add(new FinancialDataProvider.ProviderTransaction(
                "t2", new BigDecimal("-1"), "USD", TODAY, "Wrong currency", null, false));
        connection = choose(owner, connection);
        assertThat(connection.path("lastError").asText()).isEqualTo("UNUSABLE_ANSWER");
        assertThat(count("SELECT COUNT(*) FROM financial_accounts WHERE tenant_id = ?", bytes(owner.tenantId()))).isZero();
    }

    @Test
    void disconnectingStopsAccessDeletesTheTokensAndKeepsThePersonsRecords() throws Exception {
        bank.transactions.add(transaction("t1", "-20", 3, "Shop", null));
        JsonNode connection = choose(owner, connect(owner, ALL));

        assertThat(send(owner, delete(path(connection)), null).getStatus()).isEqualTo(204);

        assertNothingConnected();
        assertThat(bank.calls.stream().filter("revoke"::equals)).hasSize(1);
        assertThat(descriptions(owner)).containsExactly("Shop");
        assertThat(balance(owner)).isEqualByComparingTo("500.25");
        assertThat(events(owner)).endsWith("DISCONNECTED", "REVOKED_AT_PROVIDER");
        json(send(owner, post(path(connection) + "/update"), null), 404);
        assertThatThrownBy(() -> jdbcTemplate.update("UPDATE provider_connections SET status = 'ACTIVE', "
                + "ended_at = NULL WHERE tenant_id = ?", bytes(owner.tenantId()))).isInstanceOf(DataAccessException.class);
    }

    @Test
    void takingBackTheConsentAlsoDisconnectsEvenIfTheBankDoesNotAnswer() throws Exception {
        connect(owner, ALL);
        String consent = json(send(owner, get("/api/v1/consents?activeOnly=true"), null), 200).get(0).path("id").asText();
        bank.problem = Problem.UNAVAILABLE;

        json(send(owner, post("/api/v1/consents/" + consent + "/revocation"), null), 200);

        assertNothingConnected();
        assertThat(jdbcTemplate.queryForObject("SELECT CAST(details AS CHAR) FROM provider_connection_events "
                        + "WHERE tenant_id = ? AND event_type = 'REVOKED_AT_PROVIDER'", String.class,
                bytes(owner.tenantId()))).contains("false");
    }

    @Test
    void anExpiredConsentStopsUpdatesAndItsTokensAreCleanedUp() throws Exception {
        JsonNode connection = choose(owner, connect(owner, ALL));
        expireConsents(owner);
        old(connection);
        bank.calls.clear();

        JsonNode after = json(send(owner, get(CONNECTIONS), null), 200).get(0);
        assertThat(after.path("status").asText()).isEqualTo("NEEDS_RECONNECTING");
        ReflectionTestUtils.invokeMethod(grants, "cleanUp");
        assertThat(secrets()).isZero();
        assertThat(bank.calls).containsExactly("revoke");

        json(send(owner, post(path(connection) + "/update"), null), 200);
        assertThat(bank.calls).containsExactly("revoke");
    }

    @Test
    void anotherPersonCannotSeeUseOrEndAConnection() throws Exception {
        JsonNode connection = connect(owner, ALL);
        String accountId = connection.path("accounts").get(0).path("id").asText();

        assertThat(json(send(other, get(CONNECTIONS), null), 200)).isEmpty();
        json(send(other, post(path(connection) + "/update"), null), 404);
        json(send(other, put(path(connection) + "/accounts"), "{\"accountIds\":[\"" + accountId + "\"]}"), 404);
        assertThat(send(other, delete(path(connection)), null).getStatus()).isEqualTo(404);

        // The same bank, connected by both, stays apart.
        JsonNode theirs = connect(other, ALL);
        json(send(other, put(path(theirs) + "/accounts"), "{\"accountIds\":[\"" + accountId + "\"]}"), 400);
        assertThat(send(other, delete(path(theirs)), null).getStatus()).isEqualTo(204);
        assertThat(json(send(owner, get(CONNECTIONS), null), 200)).hasSize(1);
    }

    @Test
    void requiresASessionAndACsrfToken() throws Exception {
        assertThat(mockMvc.perform(get(CONNECTIONS)).andReturn().getResponse().getStatus()).isEqualTo(401);
        assertThat(mockMvc.perform(get(CONNECTIONS + "/institutions")).andReturn().getResponse().getStatus()).isEqualTo(401);
        assertThat(mockMvc.perform(post(CONNECTIONS).with(user(owner)).contentType(APPLICATION_JSON)
                .content(startBody("test-bank", ALL))).andReturn().getResponse().getStatus()).isEqualTo(403);
    }

    @Test
    void aGenuineNotificationOnlyMarksTheConnectionAndCountsOnce() throws Exception {
        JsonNode connection = connect(owner, ALL);
        String reference = jdbcTemplate.queryForObject("SELECT provider_reference FROM provider_connections "
                + "WHERE tenant_id = ?", String.class, bytes(owner.tenantId()));
        bank.calls.clear();

        assertThat(notify("testbank", "wrong", "e1 " + reference)).isEqualTo(401);
        assertThat(notify("nobody", "genuine", "e1 " + reference)).isEqualTo(401);
        assertThat(notify("testbank", "genuine", "x".repeat(64_001))).isEqualTo(401);
        assertThat(json(send(owner, get(CONNECTIONS), null), 200).get(0).path("updateWaiting").asBoolean()).isFalse();

        assertThat(notify("testbank", "genuine", "e1 " + reference)).isEqualTo(204);
        assertThat(notify("testbank", "genuine", "e1 " + reference)).isEqualTo(204);
        assertThat(events(owner).stream().filter("NOTIFIED"::equals)).hasSize(1);
        assertThat(bank.calls).isEmpty();
        assertThat(json(send(owner, get(CONNECTIONS), null), 200).get(0).path("updateWaiting").asBoolean()).isTrue();
        JsonNode updated = json(send(owner, post(path(connection) + "/update"), null), 200);
        assertThat(updated.path("updateWaiting").asBoolean()).isFalse();
    }

    @Test
    void deletingTheFinwatchAccountErasesTheConnectionAndTellsTheBank() throws Exception {
        choose(owner, connect(owner, ALL));
        choose(other, connect(other, ALL));
        bank.calls.clear();

        assertThat(send(owner, post("/api/v1/auth/account-deletion"), "{\"password\":\"" + PASSWORD + "\"}").getStatus())
                .isEqualTo(204);

        for (String table : List.of("provider_connections", "provider_connection_secrets", "provider_connection_events",
                "provider_authorization_attempts", "linked_accounts")) {
            assertThat(count("SELECT COUNT(*) FROM " + table + " WHERE tenant_id = ?", bytes(owner.tenantId())))
                    .as(table).isZero();
        }
        assertThat(bank.calls).containsExactly("revoke");
        assertThat(count("SELECT COUNT(*) FROM linked_accounts WHERE tenant_id = ?", bytes(other.tenantId()))).isEqualTo(1);
        assertThatThrownBy(() -> jdbcTemplate.update("DELETE FROM provider_connection_events WHERE tenant_id = ?",
                bytes(other.tenantId()))).isInstanceOf(DataAccessException.class);
    }

    private void assertNothingConnected() throws Exception {
        assertThat(json(send(owner, get(CONNECTIONS), null), 200)).isEmpty();
        assertThat(json(send(owner, get("/api/v1/consents?activeOnly=true"), null), 200)).isEmpty();
        assertThat(secrets()).isZero();
        assertThat(count("SELECT COUNT(*) FROM linked_accounts WHERE tenant_id = ?", bytes(owner.tenantId()))).isZero();
    }

    private long secrets() {
        return count("SELECT COUNT(*) FROM provider_connection_secrets WHERE tenant_id = ?", bytes(owner.tenantId()));
    }

    private String testBankStatus() throws Exception {
        for (JsonNode item : json(send(owner, get(CONNECTIONS + "/institutions"), null), 200)) {
            if (item.path("code").asText().equals("test-bank")) {
                return item.path("status").asText();
            }
        }
        return null;
    }

    private static String startBody(String institution, String scopes) {
        return "{\"institutionCode\":\"" + institution + "\",\"scopes\":[" + scopes + "],\"policyVersion\":\"policy-1\"}";
    }

    private URI begin(FinwatchUserPrincipal principal, String scopes) throws Exception {
        return URI.create(json(send(principal, post(CONNECTIONS), startBody("test-bank", scopes)), 201)
                .path("authorizationPage").asText());
    }

    private static String state(URI page) {
        assertThat(page.toString()).startsWith("https://bank.test/approve");
        return UriComponentsBuilder.fromUri(page).build().getQueryParams().getFirst("state");
    }

    private MockHttpServletResponse finish(FinwatchUserPrincipal principal, String state, String code) throws Exception {
        return send(principal, post(CONNECTIONS + "/authorization"),
                objectMapper.writeValueAsString(code == null ? Map.of("state", state) : Map.of("state", state, "code", code)));
    }

    private JsonNode connect(FinwatchUserPrincipal principal, String scopes) throws Exception {
        return json(finish(principal, state(begin(principal, scopes)), "code"), 200);
    }

    private JsonNode choose(FinwatchUserPrincipal principal, JsonNode connection) throws Exception {
        return json(send(principal, put(path(connection) + "/accounts"), "{\"accountIds\":[\""
                + connection.path("accounts").get(0).path("id").asText() + "\"]}"), 200);
    }

    private static String path(JsonNode connection) {
        return CONNECTIONS + "/" + connection.path("id").asText();
    }

    /** As if the last update was long ago. */
    private void old(JsonNode connection) {
        jdbcTemplate.update("UPDATE provider_connections SET last_synced_at = last_synced_at - INTERVAL 1 HOUR WHERE id = ?",
                (Object) bytes(UUID.fromString(connection.path("id").asText())));
    }

    /** What was agreed cannot be changed, so the test swaps in a consent that ended yesterday. */
    private void expireConsents(FinwatchUserPrincipal principal) {
        byte[] id = bytes(UUID.randomUUID());
        jdbcTemplate.update("UPDATE consents SET status = 'REVOKED', revoked_at = NOW(6) WHERE tenant_id = ?",
                (Object) bytes(principal.tenantId()));
        jdbcTemplate.update("INSERT INTO consents (id, tenant_id, user_id, provider_code, purpose, policy_version, "
                        + "granted_at, expires_at) VALUES (?, ?, ?, 'testbank', 'FINANCIAL_DATA_ACCESS', 'policy-1', "
                        + "NOW(6) - INTERVAL 2 DAY, NOW(6) - INTERVAL 1 DAY)",
                id, bytes(principal.tenantId()), bytes(principal.userId()));
        jdbcTemplate.update("INSERT INTO consent_scopes (tenant_id, consent_id, scope) VALUES (?, ?, 'READ_ACCOUNTS')",
                bytes(principal.tenantId()), id);
        jdbcTemplate.update("UPDATE provider_connections SET consent_id = ? WHERE tenant_id = ?",
                id, bytes(principal.tenantId()));
    }

    private int notify(String provider, String signature, String body) throws Exception {
        return mockMvc.perform(post("/api/v1/provider-notifications/" + provider)
                .header("X-Test-Signature", signature).content(body)).andReturn().getResponse().getStatus();
    }

    private static FinancialDataProvider.ProviderTransaction transaction(
            String id, String amount, int daysAgo, String description, String reference) {
        return new FinancialDataProvider.ProviderTransaction(
                id, new BigDecimal(amount), "GHS", TODAY.minusDays(daysAgo), description, reference, false);
    }

    private BigDecimal balance(FinwatchUserPrincipal principal) {
        return jdbcTemplate.queryForObject("SELECT current_balance FROM financial_accounts WHERE tenant_id = ?",
                BigDecimal.class, bytes(principal.tenantId()));
    }

    private List<String> descriptions(FinwatchUserPrincipal principal) {
        return jdbcTemplate.queryForList("SELECT description FROM financial_transactions WHERE tenant_id = ? "
                + "AND transaction_type IN ('INCOME', 'EXPENSE')", String.class, bytes(principal.tenantId()));
    }

    private List<String> events(FinwatchUserPrincipal principal) {
        return jdbcTemplate.queryForList("SELECT event_type FROM provider_connection_events WHERE tenant_id = ? "
                + "ORDER BY created_at", String.class, bytes(principal.tenantId()));
    }

    private MockHttpServletResponse send(
            FinwatchUserPrincipal principal, MockHttpServletRequestBuilder request, String body) throws Exception {
        request.with(user(principal)).with(csrf());
        if (body != null) {
            request.contentType(APPLICATION_JSON).content(body);
        }
        return mockMvc.perform(request).andReturn().getResponse();
    }

    private JsonNode json(MockHttpServletResponse response, int status) throws Exception {
        assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(status);
        return objectMapper.readTree(response.getContentAsByteArray());
    }

    private long count(String sql, Object... parameters) {
        Long value = jdbcTemplate.queryForObject(sql, Long.class, parameters);
        return value == null ? 0 : value;
    }

    private FinwatchUserPrincipal createUser(String name) {
        UUID tenantId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        String email = userId + "@finwatch.test";
        String hash = passwordEncoder.encode(PASSWORD);
        jdbcTemplate.update("INSERT INTO tenants (id, name, status, tenant_type) VALUES (?, ?, 'ACTIVE', 'PERSONAL')",
                bytes(tenantId), name);
        jdbcTemplate.update("INSERT INTO users (id, email, display_name, password_hash, status, country_code) "
                + "VALUES (?, ?, ?, ?, 'ACTIVE', 'GH')", bytes(userId), email, name, hash);
        jdbcTemplate.update("INSERT INTO tenant_memberships (id, tenant_id, user_id, role, status) "
                + "VALUES (?, ?, ?, 'OWNER', 'ACTIVE')", bytes(UUID.randomUUID()), bytes(tenantId), bytes(userId));
        return new FinwatchUserPrincipal(userId, tenantId, email, name, hash, "OWNER", 0, true);
    }

    static class TestBank implements FinancialDataProvider {
        private final List<String> calls = new ArrayList<>();
        private final List<ProviderTransaction> transactions = new ArrayList<>();
        private final Map<String, String> challenges = new ConcurrentHashMap<>();
        private boolean ready;
        private boolean verified;
        private Problem problem;
        private BigDecimal balance;
        private int tokenSeconds;

        private void reset() {
            calls.clear();
            transactions.clear();
            ready = true;
            verified = false;
            problem = null;
            balance = new BigDecimal("500.25");
            tokenSeconds = 3600;
        }

        @Override
        public String code() {
            return "testbank";
        }

        @Override
        public boolean ready() {
            return ready;
        }

        @Override
        public Set<ConsentScope> scopes() {
            return EnumSet.of(ConsentScope.READ_ACCOUNTS, ConsentScope.READ_BALANCES, ConsentScope.READ_TRANSACTIONS);
        }

        @Override
        public Capabilities capabilities() {
            return new Capabilities(365, false);
        }

        @Override
        public ApprovalStart startAuthorization(AuthorizedAccess access, AuthorizationRequest request) {
            assertThat(request.returnTo()).hasToString("https://finwatch.test/accounts/connected");
            challenges.put("latest", request.codeChallenge());
            return new ApprovalPage(URI.create("https://bank.test/approve?state=" + request.state()));
        }

        @Override
        public ProviderGrant completeAuthorization(AuthorizedAccess access, AuthorizationAnswer answer) {
            called("authorize");
            try {
                verified = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(
                        java.security.MessageDigest.getInstance("SHA-256").digest(answer.codeVerifier().getBytes()))
                        .equals(challenges.get("latest"));
            } catch (java.security.NoSuchAlgorithmException exception) {
                throw new IllegalStateException(exception);
            }
            return grant(tokenSeconds, UUID.randomUUID().toString());
        }

        @Override
        public ProviderGrant refresh(AuthorizedAccess access, ProviderGrant grant) {
            called("refresh");
            return grant(3600, grant.reference());
        }

        private static ProviderGrant grant(int seconds, String reference) {
            return new ProviderGrant("access-" + UUID.randomUUID(), "refresh-" + UUID.randomUUID(),
                    Instant.now().plusSeconds(seconds), reference);
        }

        @Override
        public void revoke(ProviderGrant grant) {
            called("revoke");
        }

        @Override
        public List<ProviderAccount> accounts(AuthorizedAccess access, ProviderGrant grant) {
            called("accounts");
            return List.of(
                    new ProviderAccount("0123456789", "Current account", AccountType.BANK, "0123456789", "GHS"),
                    new ProviderAccount("loan", "Loan", null, null, "GHS"));
        }

        @Override
        public ProviderBalance balance(AuthorizedAccess access, ProviderGrant grant, String providerAccountId) {
            called("balance");
            return new ProviderBalance(balance, new BigDecimal("480.00"), "GHS", null);
        }

        @Override
        public TransactionPage transactions(AuthorizedAccess access, ProviderGrant grant, String providerAccountId,
                LocalDate from, String cursor) {
            called("transactions");
            List<ProviderTransaction> known = transactions.stream()
                    .filter(transaction -> !transaction.occurredOn().isBefore(from)).toList();
            // One on each page, to prove that every page is read.
            int page = cursor == null ? 0 : Integer.parseInt(cursor);
            return new TransactionPage(known.stream().skip(page).limit(1).toList(),
                    page + 1 < known.size() ? String.valueOf(page + 1) : null);
        }

        @Override
        public Optional<ProviderNotification> verifyNotification(HttpHeaders headers, byte[] body) {
            if (!"genuine".equals(headers.getFirst("X-Test-Signature"))) {
                return Optional.empty();
            }
            String[] parts = new String(body).split(" ");
            return Optional.of(new ProviderNotification(parts[0], parts[1]));
        }

        private void called(String operation) {
            calls.add(operation);
            if (problem != null) {
                throw new ProviderException(problem, "test");
            }
        }
    }
}
