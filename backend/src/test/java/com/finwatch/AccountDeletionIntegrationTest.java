package com.finwatch;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.finwatch.identity.application.FinwatchUserPrincipal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

import static com.finwatch.identity.infrastructure.JdbcIdentityRepository.bytes;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@AutoConfigureMockMvc
class AccountDeletionIntegrationTest {
    private static final String DELETION = "/api/v1/auth/account-deletion";
    private static final String PASSWORD = "correct-horse-battery";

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
    private PasswordEncoder passwordEncoder;

    private FinwatchUserPrincipal owner;
    private FinwatchUserPrincipal other;

    @BeforeEach
    void createFilledWorkspaces() throws Exception {
        jdbcTemplate.update("DELETE FROM account_deletion_surveys");
        owner = createUser("owner");
        other = createUser("other");
        fill(owner);
        fill(other);
    }

    @Test
    void deletesEveryRowOfOnePersonAndNothingOfAnyoneElse() throws Exception {
        Map<String, Long> ownerBefore = rowsFor(owner);
        Map<String, Long> otherBefore = rowsFor(other);
        // Proves the workspace was really filled, so that empty tables below mean something.
        assertThat(ownerBefore.entrySet()).allSatisfy(row -> assertThat(row.getValue()).as(row.getKey()).isPositive());

        assertThat(delete(owner, PASSWORD, ",\"reason\":\"PRIVACY\",\"comment\":\"  Thanks  \"")).isEqualTo(204);

        assertThat(rowsFor(owner).entrySet())
                .allSatisfy(row -> assertThat(row.getValue()).as(row.getKey()).isZero());
        assertThat(rowsFor(other)).isEqualTo(otherBefore);
        assertThat(count("SELECT COUNT(*) FROM v_ledger_balance_reconciliation WHERE difference <> 0")).isZero();
        assertThat(mockMvc.perform(get("/api/v1/auth/me").with(user(owner))).andReturn().getResponse().getStatus())
                .isEqualTo(401);
    }

    @Test
    void theSurveyIsOptionalAndHoldsNothingThatIdentifiesThePerson() throws Exception {
        assertThat(delete(owner, PASSWORD, ",\"reason\":\"PRIVACY\",\"comment\":\"  Thanks  \"")).isEqualTo(204);
        assertThat(delete(other, PASSWORD, "")).isEqualTo(204);

        assertThat(jdbcTemplate.queryForList("SELECT CONCAT(reason, ':', comment) FROM account_deletion_surveys",
                String.class)).containsExactly("PRIVACY:Thanks");
        assertThat(jdbcTemplate.queryForList("SELECT column_name FROM information_schema.columns "
                + "WHERE table_schema = DATABASE() AND table_name = 'account_deletion_surveys'", String.class))
                .containsExactlyInAnyOrder("id", "reason", "comment", "created_on");
    }

    @Test
    void aWrongPasswordOrBadRequestDeletesNothing() throws Exception {
        Map<String, Long> before = rowsFor(owner);

        assertThat(delete(owner, "wrong-password-here", ",\"reason\":\"OTHER\"")).isEqualTo(400);
        assertThat(delete(owner, "", "")).isEqualTo(400);
        assertThat(delete(owner, PASSWORD, ",\"reason\":\"INVENTED\"")).isEqualTo(400);
        assertThat(delete(owner, PASSWORD, ",\"comment\":\"" + "x".repeat(501) + "\"")).isEqualTo(400);
        assertThat(mockMvc.perform(post(DELETION).with(csrf()).contentType(APPLICATION_JSON)
                .content("{\"password\":\"" + PASSWORD + "\"}")).andReturn().getResponse().getStatus()).isEqualTo(401);
        assertThat(mockMvc.perform(post(DELETION).with(user(owner)).contentType(APPLICATION_JSON)
                .content("{\"password\":\"" + PASSWORD + "\"}")).andReturn().getResponse().getStatus()).isEqualTo(403);

        assertThat(rowsFor(owner)).isEqualTo(before);
        assertThat(count("SELECT COUNT(*) FROM account_deletion_surveys")).isZero();
    }

    @Test
    void identifiersInTheRequestCannotDeleteSomeoneElse() throws Exception {
        Map<String, Long> before = rowsFor(other);

        assertThat(delete(owner, PASSWORD, ",\"userId\":\"" + other.userId() + "\",\"tenantId\":\""
                + other.tenantId() + "\"")).isEqualTo(204);

        assertThat(rowsFor(other)).isEqualTo(before);
    }

    @Test
    void aSharedWorkspaceIsNotDeleted() throws Exception {
        jdbcTemplate.update("INSERT INTO tenant_memberships (id, tenant_id, user_id, role, status) "
                        + "VALUES (?, ?, ?, 'MEMBER', 'ACTIVE')",
                bytes(UUID.randomUUID()), bytes(owner.tenantId()), bytes(other.userId()));
        Map<String, Long> before = rowsFor(owner);

        assertThat(delete(owner, PASSWORD, "")).isEqualTo(409);
        assertThat(delete(other, PASSWORD, "")).isEqualTo(409);

        assertThat(rowsFor(owner)).isEqualTo(before);
    }

    @Test
    void theLedgerIsStillAppendOnlyAfterADeletion() throws Exception {
        assertThat(delete(owner, PASSWORD, "")).isEqualTo(204);

        for (String table : List.of("ledger_entries", "ledger_audit_events", "financial_transactions",
                "consent_events", "consent_scopes", "consents")) {
            // Several tries, because the pool may hand out the connection that ran the deletion.
            for (int attempt = 0; attempt < 12; attempt++) {
                assertThatThrownBy(() -> jdbcTemplate.update(
                        "DELETE FROM " + table + " WHERE tenant_id = ?", bytes(other.tenantId())))
                        .as(table).isInstanceOf(DataAccessException.class);
            }
        }
    }

    @Test
    void theCurrentSessionEndsAndTheEmailCanBeUsedAgain() throws Exception {
        MockHttpSession session = new MockHttpSession();
        assertThat(mockMvc.perform(post(DELETION).session(session).with(user(owner)).with(csrf())
                .contentType(APPLICATION_JSON).content("{\"password\":\"" + PASSWORD + "\"}"))
                .andReturn().getResponse().getStatus()).isEqualTo(204);

        assertThat(session.isInvalid()).isTrue();
        assertThat(count("SELECT COUNT(*) FROM users WHERE email = ?", owner.email())).isZero();
    }

    /** Rows per table that belong to this person, for every table that mentions a tenant or user. */
    private Map<String, Long> rowsFor(FinwatchUserPrincipal principal) {
        Map<String, Long> rows = new TreeMap<>();
        jdbcTemplate.query("SELECT c.table_name, c.column_name FROM information_schema.columns c "
                        + "JOIN information_schema.tables t ON t.table_schema = c.table_schema "
                        + "AND t.table_name = c.table_name AND t.table_type = 'BASE TABLE' "
                        + "WHERE c.table_schema = DATABASE() AND c.column_name IN ('tenant_id', 'user_id', 'actor_id')",
                resultSet -> {
                    String table = resultSet.getString(1);
                    String column = resultSet.getString(2);
                    UUID id = column.equals("tenant_id") ? principal.tenantId() : principal.userId();
                    rows.put(table + "." + column,
                            count("SELECT COUNT(*) FROM " + table + " WHERE " + column + " = ?", bytes(id)));
                });
        rows.put("users.id", count("SELECT COUNT(*) FROM users WHERE id = ?", bytes(principal.userId())));
        rows.put("tenants.id", count("SELECT COUNT(*) FROM tenants WHERE id = ?", bytes(principal.tenantId())));
        return rows;
    }

    private void fill(FinwatchUserPrincipal principal) throws Exception {
        String account = json(send(principal, post("/api/v1/accounts"), "{\"name\":\"Bank\",\"type\":\"BANK\","
                + "\"currency\":\"GHS\",\"currentBalance\":500,\"includeInTracking\":true}")).path("id").asText();
        String category = json(send(principal, post("/api/v1/transaction-categories"),
                "{\"kind\":\"EXPENSE\",\"name\":\"Food\"}")).path("id").asText();
        String expense = json(send(principal, post("/api/v1/transactions"), "{\"type\":\"EXPENSE\",\"accountId\":\""
                + account + "\",\"amount\":20,\"currency\":\"GHS\",\"categoryId\":\"" + category
                + "\",\"description\":\"Lunch\",\"occurredOn\":\"2026-03-14\"}")).path("id").asText();
        json(send(principal, post("/api/v1/transactions/" + expense + "/reversal"), null));
        String goal = json(send(principal, post("/api/v1/savings-goals"), "{\"name\":\"Laptop\",\"targetAmount\":900,"
                + "\"currency\":\"GHS\",\"targetDate\":\"" + LocalDate.now().plusYears(1)
                + "\",\"fundingAccountId\":\"" + account + "\"}")).path("id").asText();
        json(send(principal, post("/api/v1/savings-goals/" + goal + "/contributions"), "{\"accountId\":\"" + account
                + "\",\"amount\":50,\"currency\":\"GHS\",\"occurredOn\":\"2026-03-15\"}"));
        assertThat(send(principal, put("/api/v1/onboarding/profile"), "{\"countryCode\":\"GH\"}").getStatus())
                .isEqualTo(204);
        assertThat(send(principal, post("/api/v1/auth/security-question"),
                "{\"questionId\":\"first_pet\",\"answer\":\"Rex the dog\"}").getStatus()).isEqualTo(204);
        jdbcTemplate.update("INSERT IGNORE INTO integration_providers (code, name, kind) "
                + "VALUES ('test-only', 'Test only', 'FINANCIAL_DATA')");
        jdbcTemplate.update("INSERT INTO investment_holdings (id, tenant_id, kind, symbol, code, name, quantity, "
                        + "currency) VALUES (?, ?, 'CRYPTO', 'bitcoin', 'BTC', 'Bitcoin', 1, 'USD')",
                bytes(UUID.randomUUID()), bytes(principal.tenantId()));
        jdbcTemplate.update("INSERT INTO passkeys (id, user_id, credential_id, public_key, attestation_object, "
                        + "signature_count, transports, backup_eligible, backup_state, name) "
                        + "VALUES (?, ?, ?, 'k', 'a', 0, '', FALSE, FALSE, 'Phone')",
                bytes(UUID.randomUUID()), bytes(principal.userId()), bytes(UUID.randomUUID()));
        byte[] consent = bytes(UUID.randomUUID());
        jdbcTemplate.update("INSERT INTO consents (id, tenant_id, user_id, provider_code, purpose, policy_version, "
                        + "expires_at) VALUES (?, ?, ?, 'test-only', 'FINANCIAL_DATA_ACCESS', 'v1', "
                        + "CURRENT_TIMESTAMP(6) + INTERVAL 1 DAY)",
                consent, bytes(principal.tenantId()), bytes(principal.userId()));
        jdbcTemplate.update("INSERT INTO consent_scopes (tenant_id, consent_id, scope) VALUES (?, ?, 'READ_ACCOUNTS')",
                bytes(principal.tenantId()), consent);
        jdbcTemplate.update("INSERT INTO consent_events (id, tenant_id, consent_id, actor_id, event_type, details) "
                        + "VALUES (?, ?, ?, ?, 'GRANTED', '{}')",
                bytes(UUID.randomUUID()), bytes(principal.tenantId()), consent, bytes(principal.userId()));
        byte[] connection = bytes(UUID.randomUUID());
        jdbcTemplate.update("INSERT INTO provider_connections (id, tenant_id, user_id, consent_id, provider_code, "
                        + "country_code, institution_code) VALUES (?, ?, ?, ?, 'test-only', 'GH', 'gcb-bank')",
                connection, bytes(principal.tenantId()), bytes(principal.userId()), consent);
        jdbcTemplate.update("INSERT INTO provider_connection_secrets (tenant_id, connection_id, sealed_grant) "
                + "VALUES (?, ?, 'x:')", bytes(principal.tenantId()), connection);
        jdbcTemplate.update("INSERT INTO provider_authorization_attempts (state_hash, tenant_id, connection_id, "
                        + "sealed_verifier, expires_at) VALUES (?, ?, ?, 'x:', NOW(6))",
                java.util.Arrays.copyOf(bytes(UUID.randomUUID()), 32), bytes(principal.tenantId()), connection);
        jdbcTemplate.update("INSERT INTO linked_accounts (id, tenant_id, connection_id, sealed_provider_id, name, "
                        + "account_type, currency, financial_account_id) VALUES (?, ?, ?, 'x:', 'Bank', 'BANK', 'GHS', ?)",
                bytes(UUID.randomUUID()), bytes(principal.tenantId()), connection, bytes(UUID.fromString(account)));
        jdbcTemplate.update("INSERT INTO external_transactions (id, tenant_id, connection_id, financial_account_id, "
                        + "source_hash, amount, currency, occurred_on, status) VALUES (?, ?, ?, ?, ?, 1, 'GHS', '2026-01-01', 'NEW')",
                bytes(UUID.randomUUID()), bytes(principal.tenantId()), connection, bytes(UUID.fromString(account)),
                java.util.Arrays.copyOf(bytes(UUID.randomUUID()), 32));
        jdbcTemplate.update("INSERT INTO external_balances (id, tenant_id, connection_id, financial_account_id, "
                        + "current_balance, currency, reported_at) VALUES (?, ?, ?, ?, 1, 'GHS', NOW(6))",
                bytes(UUID.randomUUID()), bytes(principal.tenantId()), connection, bytes(UUID.fromString(account)));
        jdbcTemplate.update("INSERT INTO provider_connection_events (id, tenant_id, connection_id, event_type, details) "
                + "VALUES (?, ?, ?, 'STARTED', '{}')", bytes(UUID.randomUUID()), bytes(principal.tenantId()), connection);
        for (String table : List.of("email_verification_tokens", "password_reset_tokens")) {
            jdbcTemplate.update("INSERT INTO " + table + " (id, user_id, token_hash, expires_at) VALUES (?, ?, ?, NOW(6))",
                    bytes(UUID.randomUUID()), bytes(principal.userId()),
                    java.util.Arrays.copyOf(bytes(UUID.randomUUID()), 32));
        }
        jdbcTemplate.update("INSERT INTO email_verification_codes (id, user_id, code_hash, expires_at) "
                + "VALUES (?, ?, 'test-hash', NOW(6))", bytes(UUID.randomUUID()), bytes(principal.userId()));
    }

    private int delete(FinwatchUserPrincipal principal, String password, String extra) throws Exception {
        return send(principal, post(DELETION), "{\"password\":\"" + password + "\"" + extra + "}").getStatus();
    }

    private MockHttpServletResponse send(
            FinwatchUserPrincipal principal, MockHttpServletRequestBuilder request, String body) throws Exception {
        request.with(user(principal)).with(csrf()).header("Idempotency-Key", UUID.randomUUID().toString());
        if (body != null) {
            request.contentType(APPLICATION_JSON).content(body);
        }
        return mockMvc.perform(request).andReturn().getResponse();
    }

    private JsonNode json(MockHttpServletResponse response) throws Exception {
        assertThat(response.getStatus()).as(response.getContentAsString()).isBetween(200, 201);
        return objectMapper.readTree(response.getContentAsString());
    }

    private long count(String sql, Object... parameters) {
        Long value = jdbcTemplate.queryForObject(sql, Long.class, parameters);
        return value == null ? 0 : value;
    }

    private FinwatchUserPrincipal createUser(String name) {
        UUID tenantId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        String email = name + "-" + userId + "@example.test";
        String hash = passwordEncoder.encode(PASSWORD);
        jdbcTemplate.update("INSERT INTO tenants (id, name, status, tenant_type) VALUES (?, ?, 'ACTIVE', 'PERSONAL')",
                bytes(tenantId), name);
        jdbcTemplate.update("INSERT INTO users (id, email, display_name, password_hash, status) "
                + "VALUES (?, ?, ?, ?, 'ACTIVE')", bytes(userId), email, name, hash);
        jdbcTemplate.update("INSERT INTO tenant_memberships (id, tenant_id, user_id, role, status) "
                + "VALUES (?, ?, ?, 'OWNER', 'ACTIVE')", bytes(UUID.randomUUID()), bytes(tenantId), bytes(userId));
        return new FinwatchUserPrincipal(userId, tenantId, email, name, hash, "OWNER", 0, true);
    }
}
