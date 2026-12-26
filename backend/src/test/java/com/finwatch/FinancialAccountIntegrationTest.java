package com.finwatch;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.finwatch.identity.application.FinwatchUserPrincipal;
import com.finwatch.identity.infrastructure.JdbcIdentityRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@AutoConfigureMockMvc
class FinancialAccountIntegrationTest {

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

    private TestUser owner;
    private TestUser otherUser;

    @BeforeEach
    void createUsersAndTenants() {
        String suffix = UUID.randomUUID().toString();
        owner = createTestUser("owner-" + suffix + "@example.test", "Owner");
        otherUser = createTestUser("other-" + suffix + "@example.test", "Other");
    }

    @Test
    void createsAndRetrievesAccountsOnlyInsideAuthenticatedTenant() throws Exception {
        String accountId = createAccount(owner, validAccount("Everyday", "GHS", "1250.5000"));

        JsonNode ownAccount = getAccount(owner, accountId, 200);
        assertThat(ownAccount.path("name").asText()).isEqualTo("Everyday");
        assertThat(ownAccount.path("currency").asText()).isEqualTo("GHS");
        assertThat(ownAccount.path("currentBalance").decimalValue())
                .isEqualByComparingTo(new BigDecimal("1250.5000"));

        getAccount(otherUser, accountId, 404);
        JsonNode otherList = objectMapper.readTree(mockMvc.perform(get("/api/v1/accounts")
                        .with(user(otherUser.principal())))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString());
        assertThat(otherList).isEmpty();
    }

    @Test
    void keepsOnlyTheLastFourDigitsAndShowsThemOnlyToTheOwner() throws Exception {
        String request = validAccount("Numbered", "GHS", "10");
        String withDigits = request.replace("\"currency\"", "\"accountNumberLast4\":\"0427\",\"currency\"");
        String accountId = createAccount(owner, withDigits);

        JsonNode account = getAccount(owner, accountId, 200);
        assertThat(account.path("accountNumberLast4").asText()).isEqualTo("0427");
        getAccount(otherUser, accountId, 404);
        assertThat(getAccount(owner, createAccount(owner, request), 200).path("accountNumberLast4").isNull()).isTrue();

        for (String refused : java.util.List.of("1234567890123", "123", "12a4", "٠٤٢٧")) {
            String body = mockMvc.perform(post("/api/v1/accounts")
                            .with(user(owner.principal())).with(csrf())
                            .contentType(APPLICATION_JSON)
                            .content(withDigits.replace("0427", refused)))
                    .andExpect(status().isBadRequest())
                    .andReturn().getResponse().getContentAsString();
            assertThat(body).doesNotContain(refused);
        }
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> jdbcTemplate.update(
                        "UPDATE financial_accounts SET account_number_last4 = '12x4' WHERE tenant_id = ?",
                        JdbcIdentityRepository.bytes(owner.tenantId())))
                .isInstanceOf(org.springframework.dao.DataAccessException.class);

        // Changing the number, or removing it, leaves the ledger-backed balance alone.
        for (String digits : new String[] {"\"9911\"", "null"}) {
            mockMvc.perform(put("/api/v1/accounts/" + accountId)
                            .with(user(owner.principal())).with(csrf())
                            .contentType(APPLICATION_JSON)
                            .content("{\"name\":\"Numbered\",\"type\":\"BANK\",\"currency\":\"GHS\","
                                    + "\"accountNumberLast4\":" + digits + "}"))
                    .andExpect(status().isOk());
            JsonNode updated = getAccount(owner, accountId, 200);
            assertThat(updated.path("accountNumberLast4").asText()).isEqualTo(digits.replace("\"", ""));
            assertThat(updated.path("currentBalance").decimalValue()).isEqualByComparingTo(new BigDecimal("10"));
        }
    }

    @Test
    void anotherTenantCannotUpdateOrDeleteAnAccount() throws Exception {
        String accountId = createAccount(owner, validAccount("Private", "USD", "250.00"));
        String update = "{\"name\":\"Hijacked\",\"type\":\"BANK\","
                + "\"providerName\":\"Other Bank\",\"currency\":\"USD\"}";

        mockMvc.perform(put("/api/v1/accounts/" + accountId)
                        .with(user(otherUser.principal()))
                        .with(csrf())
                        .contentType(APPLICATION_JSON)
                        .content(update))
                .andExpect(status().isNotFound());

        mockMvc.perform(delete("/api/v1/accounts/" + accountId)
                        .with(user(otherUser.principal()))
                        .with(csrf()))
                .andExpect(status().isNotFound());

        JsonNode unchanged = getAccount(owner, accountId, 200);
        assertThat(unchanged.path("name").asText()).isEqualTo("Private");
        assertThat(unchanged.path("currentBalance").decimalValue())
                .isEqualByComparingTo(new BigDecimal("250.00"));
    }

    @Test
    void deactivationAndTrackingExclusionPreserveAccountData() throws Exception {
        String accountId = createAccount(owner, validAccount("Savings", "GHS", "80.75"));

        mockMvc.perform(patch("/api/v1/accounts/" + accountId + "/status")
                        .with(user(owner.principal()))
                        .with(csrf())
                        .contentType(APPLICATION_JSON)
                        .content("{\"status\":\"INACTIVE\"}"))
                .andExpect(status().isOk());

        mockMvc.perform(patch("/api/v1/accounts/" + accountId + "/tracking")
                        .with(user(owner.principal()))
                        .with(csrf())
                        .contentType(APPLICATION_JSON)
                        .content("{\"includeInTracking\":false}"))
                .andExpect(status().isOk());

        JsonNode account = getAccount(owner, accountId, 200);
        assertThat(account.path("status").asText()).isEqualTo("INACTIVE");
        assertThat(account.path("includeInTracking").asBoolean()).isFalse();
        assertThat(account.path("currentBalance").decimalValue())
                .isEqualByComparingTo(new BigDecimal("80.75"));
        Integer storedRows = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM financial_accounts WHERE id = ? AND tenant_id = ?",
                Integer.class,
                JdbcIdentityRepository.bytes(UUID.fromString(accountId)),
                JdbcIdentityRepository.bytes(owner.tenantId()));
        assertThat(storedRows).isEqualTo(1);
    }

    @Test
    void invalidAccountDataIsRejectedBeforePersistence() throws Exception {
        mockMvc.perform(post("/api/v1/accounts")
                        .with(user(owner.principal()))
                        .with(csrf())
                        .contentType(APPLICATION_JSON)
                        .content(validAccount("Invalid currency", "gHs", "1.00")))
                .andExpect(status().isBadRequest());

        mockMvc.perform(post("/api/v1/accounts")
                        .with(user(owner.principal()))
                        .with(csrf())
                        .contentType(APPLICATION_JSON)
                        .content(validAccount("Excess precision", "BTC", "1.123456789")))
                .andExpect(status().isBadRequest());

        Integer accountCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM financial_accounts WHERE tenant_id = ?",
                Integer.class,
                JdbcIdentityRepository.bytes(owner.tenantId()));
        assertThat(accountCount).isZero();
    }

    @Test
    void aRemovedAccountKeepsItsBalanceAndCanBeRestoredByItsOwnerOnly() throws Exception {
        String id = createAccount(owner, validAccount("Active balance", "USD", "1.00"));
        restore(owner, id, 409);

        mockMvc.perform(delete("/api/v1/accounts/" + id).with(user(owner.principal())).with(csrf()))
                .andExpect(status().isNoContent());
        JsonNode removed = getAccount(owner, id, 200);
        assertThat(removed.path("status").asText()).isEqualTo("ARCHIVED");
        assertThat(removed.path("includeInTracking").asBoolean()).isFalse();
        assertThat(removed.path("currentBalance").decimalValue()).isEqualByComparingTo("1.00");

        restore(otherUser, id, 404);
        assertThat(getAccount(owner, id, 200).path("status").asText()).isEqualTo("ARCHIVED");
        restore(owner, id, 200);
        JsonNode restored = getAccount(owner, id, 200);
        assertThat(restored.path("status").asText()).isEqualTo("ACTIVE");
        assertThat(restored.path("includeInTracking").asBoolean()).isTrue();
        assertThat(restored.path("currentBalance").decimalValue()).isEqualByComparingTo("1.00");
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM v_ledger_balance_reconciliation WHERE difference <> 0", Integer.class)).isZero();
    }

    private void restore(TestUser user, String accountId, int expectedStatus) throws Exception {
        mockMvc.perform(post("/api/v1/accounts/" + accountId + "/restore")
                        .with(user(user.principal())).with(csrf()))
                .andExpect(status().is(expectedStatus));
    }

    @Test
    void archivingRetainsTheRecordAndItsLedger() throws Exception {
        String zeroId = createAccount(owner, validAccount("Empty wallet", "BTC", "0"));
        mockMvc.perform(delete("/api/v1/accounts/" + zeroId)
                        .with(user(owner.principal()))
                        .with(csrf()))
                .andExpect(status().isNoContent());

        assertThat(getAccount(owner, zeroId, 200).path("status").asText()).isEqualTo("ARCHIVED");
        JsonNode defaultList = objectMapper.readTree(mockMvc.perform(get("/api/v1/accounts")
                        .with(user(owner.principal())))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString());
        assertThat(defaultList).noneMatch(account -> account.path("id").asText().equals(zeroId));

        JsonNode archivedList = objectMapper.readTree(mockMvc.perform(get("/api/v1/accounts")
                        .param("includeArchived", "true")
                        .with(user(owner.principal())))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString());
        assertThat(archivedList).anyMatch(account -> account.path("id").asText().equals(zeroId));
        Integer persisted = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM financial_accounts WHERE id = ?",
                Integer.class,
                JdbcIdentityRepository.bytes(UUID.fromString(zeroId)));
        assertThat(persisted).isEqualTo(1);
        UUID linkedLedgerId = jdbcTemplate.queryForObject(
                "SELECT id FROM ledger_accounts WHERE tenant_id = ? AND financial_account_id = ?",
                (resultSet, rowNum) -> uuid(resultSet.getBytes("id")),
                JdbcIdentityRepository.bytes(owner.tenantId()),
                JdbcIdentityRepository.bytes(UUID.fromString(zeroId)));
        assertThatThrownBy(() -> jdbcTemplate.update(
                "DELETE FROM ledger_accounts WHERE tenant_id = ? AND id = ?",
                JdbcIdentityRepository.bytes(owner.tenantId()),
                JdbcIdentityRepository.bytes(linkedLedgerId)))
                .isInstanceOf(DataAccessException.class);
    }

    @Test
    void createsBalancedOpeningEntriesForAssetAndLiabilityAccounts() throws Exception {
        String liabilityRequest = validAccount("Loan", "GHS", "1250.00")
                .replace("\"providerName\"", "\"accountClass\":\"LIABILITY\",\"providerName\"");
        String liabilityId = createAccount(owner, liabilityRequest);
        String negativeAssetId = createAccount(owner, validAccount("Overdrawn", "USD", "-45.50"));

        assertOpeningEntry(liabilityId, "LIABILITY", "CREDIT", "1250.00000000");
        assertOpeningEntry(negativeAssetId, "ASSET", "CREDIT", "45.50000000");

        Integer unmatchedProjections = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM v_ledger_balance_reconciliation "
                        + "WHERE tenant_id = ? AND difference <> 0",
                Integer.class,
                JdbcIdentityRepository.bytes(owner.tenantId()));
        assertThat(unmatchedProjections).isZero();
    }

    @Test
    void ledgerRelationshipsAreTenantScopedAndRejectInvalidAmounts() throws Exception {
        String accountId = createAccount(owner, validAccount("Owner asset", "USD", "10.00"));
        UUID accountLedgerId = jdbcTemplate.queryForObject(
                "SELECT id FROM ledger_accounts WHERE tenant_id = ? AND financial_account_id = ?",
                (resultSet, rowNum) -> uuid(resultSet.getBytes("id")),
                JdbcIdentityRepository.bytes(owner.tenantId()),
                JdbcIdentityRepository.bytes(UUID.fromString(accountId)));
        UUID categoryId = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO transaction_categories (id, tenant_id, name, kind) "
                        + "VALUES (?, ?, 'Food', 'EXPENSE')",
                JdbcIdentityRepository.bytes(categoryId),
                JdbcIdentityRepository.bytes(owner.tenantId()));
        assertThatThrownBy(() -> jdbcTemplate.update(
                "INSERT INTO transaction_categories (id, tenant_id, name, kind) "
                        + "VALUES (?, ?, 'Food', 'EXPENSE')",
                JdbcIdentityRepository.bytes(UUID.randomUUID()),
                JdbcIdentityRepository.bytes(owner.tenantId())))
                .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> jdbcTemplate.update(
                "INSERT INTO financial_transactions "
                        + "(id, tenant_id, transaction_type, status, description, occurred_at, actor_id, "
                        + "category_id, idempotency_key, request_hash) "
                        + "VALUES (?, ?, 'EXPENSE', 'DRAFT', ?, ?, ?, ?, ?, ?)",
                JdbcIdentityRepository.bytes(UUID.randomUUID()),
                JdbcIdentityRepository.bytes(otherUser.tenantId()),
                "Cross-tenant category reference",
                Timestamp.valueOf(LocalDateTime.now(ZoneOffset.UTC)),
                JdbcIdentityRepository.bytes(otherUser.principal().userId()),
                JdbcIdentityRepository.bytes(categoryId),
                "cross-category:" + UUID.randomUUID(),
                new byte[32]))
                .isInstanceOf(DataAccessException.class);

        UUID otherTenantTransactionId = createDraftTransaction(otherUser);

        assertThatThrownBy(() -> jdbcTemplate.update(
                "INSERT INTO ledger_entries "
                        + "(id, tenant_id, transaction_id, ledger_account_id, line_number, side, amount, currency) "
                        + "VALUES (?, ?, ?, ?, 1, 'DEBIT', 1.00, 'USD')",
                JdbcIdentityRepository.bytes(UUID.randomUUID()),
                JdbcIdentityRepository.bytes(otherUser.tenantId()),
                JdbcIdentityRepository.bytes(otherTenantTransactionId),
                JdbcIdentityRepository.bytes(accountLedgerId)))
                .isInstanceOf(DataAccessException.class);

        UUID ownerDraftTransactionId = createDraftTransaction(owner);
        assertThatThrownBy(() -> jdbcTemplate.update(
                "INSERT INTO ledger_entries "
                        + "(id, tenant_id, transaction_id, ledger_account_id, line_number, side, amount, currency) "
                        + "VALUES (?, ?, ?, ?, 1, 'DEBIT', 0, 'USD')",
                JdbcIdentityRepository.bytes(UUID.randomUUID()),
                JdbcIdentityRepository.bytes(owner.tenantId()),
                JdbcIdentityRepository.bytes(ownerDraftTransactionId),
                JdbcIdentityRepository.bytes(accountLedgerId)))
                .isInstanceOf(DataAccessException.class);
    }

    @Test
    void ledgerAuditEventsAndPostedEntriesAreAppendOnly() throws Exception {
        String accountId = createAccount(owner, validAccount("Posted asset", "GHS", "8.00"));
        UUID accountIdBytes = UUID.fromString(accountId);
        UUID accountLedgerId = jdbcTemplate.queryForObject(
                "SELECT id FROM ledger_accounts WHERE tenant_id = ? AND financial_account_id = ?",
                (resultSet, rowNum) -> uuid(resultSet.getBytes("id")),
                JdbcIdentityRepository.bytes(owner.tenantId()),
                JdbcIdentityRepository.bytes(accountIdBytes));
        UUID ledgerEntryId = jdbcTemplate.queryForObject(
                "SELECT entry.id FROM ledger_entries entry "
                        + "JOIN financial_transactions transaction_record "
                        + "ON transaction_record.tenant_id = entry.tenant_id "
                        + "AND transaction_record.id = entry.transaction_id "
                        + "WHERE entry.tenant_id = ? AND transaction_record.transaction_type = 'OPENING_BALANCE' "
                        + "AND entry.ledger_account_id = (SELECT id FROM ledger_accounts "
                        + "WHERE tenant_id = ? AND financial_account_id = ?) LIMIT 1",
                (resultSet, rowNum) -> uuid(resultSet.getBytes("id")),
                JdbcIdentityRepository.bytes(owner.tenantId()),
                JdbcIdentityRepository.bytes(owner.tenantId()),
                JdbcIdentityRepository.bytes(accountIdBytes));
        UUID postedTransactionId = jdbcTemplate.queryForObject(
                "SELECT transaction_id FROM ledger_entries WHERE id = ?",
                (resultSet, rowNum) -> uuid(resultSet.getBytes("transaction_id")),
                JdbcIdentityRepository.bytes(ledgerEntryId));
        assertThatThrownBy(() -> jdbcTemplate.update(
                "UPDATE ledger_entries SET amount = 9.00 WHERE id = ?",
                JdbcIdentityRepository.bytes(ledgerEntryId)))
                .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> insertLedgerEntry(
                owner, postedTransactionId, accountLedgerId, 3, "DEBIT", "1.00", "GHS"))
                .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> jdbcTemplate.update(
                "DELETE FROM ledger_entries WHERE id = ?",
                JdbcIdentityRepository.bytes(ledgerEntryId)))
                .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> jdbcTemplate.update(
                "UPDATE financial_transactions SET description = 'Changed' "
                        + "WHERE tenant_id = ? AND id = ?",
                JdbcIdentityRepository.bytes(owner.tenantId()),
                JdbcIdentityRepository.bytes(postedTransactionId)))
                .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> jdbcTemplate.update(
                "DELETE FROM financial_transactions WHERE tenant_id = ? AND id = ?",
                JdbcIdentityRepository.bytes(owner.tenantId()),
                JdbcIdentityRepository.bytes(postedTransactionId)))
                .isInstanceOf(DataAccessException.class);

        UUID auditId = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO ledger_audit_events "
                        + "(id, tenant_id, actor_id, transaction_id, action, event_data) "
                        + "VALUES (?, ?, ?, NULL, 'TEST_EVENT', CAST('{\"test\":true}' AS JSON))",
                JdbcIdentityRepository.bytes(auditId),
                JdbcIdentityRepository.bytes(owner.tenantId()),
                JdbcIdentityRepository.bytes(owner.principal().userId()));
        assertThatThrownBy(() -> jdbcTemplate.update(
                "UPDATE ledger_audit_events SET action = 'CHANGED' WHERE id = ?",
                JdbcIdentityRepository.bytes(auditId)))
                .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> jdbcTemplate.update(
                "DELETE FROM ledger_audit_events WHERE id = ?",
                JdbcIdentityRepository.bytes(auditId)))
                .isInstanceOf(DataAccessException.class);
    }

    @Test
    void databaseRejectsUnbalancedAndCrossCurrencyJournalsWhenPosting() throws Exception {
        String usdAccount = createAccount(owner, validAccount("USD account", "USD", "0"));
        String ghsAccount = createAccount(owner, validAccount("GHS account", "GHS", "0"));
        UUID usdLedgerId = ledgerAccountId(UUID.fromString(usdAccount));
        UUID ghsLedgerId = ledgerAccountId(UUID.fromString(ghsAccount));

        UUID unbalancedTransaction = createDraftTransaction(owner);
        insertLedgerEntry(owner, unbalancedTransaction, usdLedgerId, 1, "DEBIT", "5.00", "USD");
        insertLedgerEntry(owner, unbalancedTransaction, usdLedgerId, 2, "CREDIT", "4.00", "USD");
        assertPostingRejected(unbalancedTransaction);

        UUID crossCurrencyTransaction = createDraftTransaction(owner);
        insertLedgerEntry(owner, crossCurrencyTransaction, usdLedgerId, 1, "DEBIT", "5.00", "USD");
        insertLedgerEntry(owner, crossCurrencyTransaction, ghsLedgerId, 2, "CREDIT", "5.00", "GHS");
        assertPostingRejected(crossCurrencyTransaction);
    }

    private TestUser createTestUser(String email, String displayName) {
        UUID userId = UUID.randomUUID();
        UUID tenantId = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO tenants (id, name, status) VALUES (?, ?, 'ACTIVE')",
                JdbcIdentityRepository.bytes(tenantId),
                displayName + " tenant");
        jdbcTemplate.update(
                "INSERT INTO users (id, email, display_name, password_hash, status) "
                        + "VALUES (?, ?, ?, ?, 'ACTIVE')",
                JdbcIdentityRepository.bytes(userId),
                email,
                displayName,
                "test-password-hash");
        jdbcTemplate.update(
                "INSERT INTO tenant_memberships (id, tenant_id, user_id, role, status) "
                        + "VALUES (?, ?, ?, 'OWNER', 'ACTIVE')",
                JdbcIdentityRepository.bytes(UUID.randomUUID()),
                JdbcIdentityRepository.bytes(tenantId),
                JdbcIdentityRepository.bytes(userId));
        return new TestUser(
                tenantId,
                new FinwatchUserPrincipal(
                        userId,
                        tenantId,
                        email,
                        displayName,
                        "test-password-hash",
                        "OWNER",
                        0,
                        true));
    }

    private String createAccount(TestUser user, String request) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/accounts")
                        .with(user(user.principal()))
                        .with(csrf())
                        .contentType(APPLICATION_JSON)
                        .content(request))
                .andExpect(status().isCreated())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString()).path("id").asText();
    }

    private UUID createDraftTransaction(TestUser user) {
        UUID transactionId = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO financial_transactions "
                        + "(id, tenant_id, transaction_type, status, description, occurred_at, actor_id, "
                        + "category_id, idempotency_key, request_hash) "
                        + "VALUES (?, ?, 'EXPENSE', 'DRAFT', ?, ?, ?, ?, ?, ?)",
                JdbcIdentityRepository.bytes(transactionId),
                JdbcIdentityRepository.bytes(user.tenantId()),
                "Integration test draft",
                Timestamp.valueOf(LocalDateTime.now(ZoneOffset.UTC)),
                JdbcIdentityRepository.bytes(user.principal().userId()),
                null,
                "test-draft:" + transactionId,
                new byte[32]);
        return transactionId;
    }

    private UUID ledgerAccountId(UUID financialAccountId) {
        return jdbcTemplate.queryForObject(
                "SELECT id FROM ledger_accounts WHERE tenant_id = ? AND financial_account_id = ?",
                (resultSet, rowNum) -> uuid(resultSet.getBytes("id")),
                JdbcIdentityRepository.bytes(owner.tenantId()),
                JdbcIdentityRepository.bytes(financialAccountId));
    }

    private void insertLedgerEntry(
            TestUser user,
            UUID transactionId,
            UUID ledgerAccountId,
            int lineNumber,
            String side,
            String amount,
            String currency) {
        jdbcTemplate.update(
                "INSERT INTO ledger_entries "
                        + "(id, tenant_id, transaction_id, ledger_account_id, line_number, side, amount, currency) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                JdbcIdentityRepository.bytes(UUID.randomUUID()),
                JdbcIdentityRepository.bytes(user.tenantId()),
                JdbcIdentityRepository.bytes(transactionId),
                JdbcIdentityRepository.bytes(ledgerAccountId),
                lineNumber,
                side,
                new BigDecimal(amount),
                currency);
    }

    private void assertPostingRejected(UUID transactionId) {
        assertThatThrownBy(() -> jdbcTemplate.update(
                "UPDATE financial_transactions SET status = 'POSTED', posted_at = CURRENT_TIMESTAMP(6) "
                        + "WHERE tenant_id = ? AND id = ?",
                JdbcIdentityRepository.bytes(owner.tenantId()),
                JdbcIdentityRepository.bytes(transactionId)))
                .isInstanceOf(DataAccessException.class);
        String state = jdbcTemplate.queryForObject(
                "SELECT status FROM financial_transactions WHERE tenant_id = ? AND id = ?",
                String.class,
                JdbcIdentityRepository.bytes(owner.tenantId()),
                JdbcIdentityRepository.bytes(transactionId));
        assertThat(state).isEqualTo("DRAFT");
    }

    private void assertOpeningEntry(
            String accountId,
            String expectedClass,
            String expectedSide,
            String expectedAmount) {
        String[] result = jdbcTemplate.queryForObject(
                "SELECT ledger.account_class, ledger.normal_side, entry.side, CAST(entry.amount AS CHAR) "
                        + "FROM ledger_accounts ledger "
                        + "JOIN ledger_entries entry ON entry.tenant_id = ledger.tenant_id "
                        + "AND entry.ledger_account_id = ledger.id "
                        + "JOIN financial_transactions transaction_record "
                        + "ON transaction_record.tenant_id = entry.tenant_id "
                        + "AND transaction_record.id = entry.transaction_id "
                        + "WHERE ledger.tenant_id = ? AND ledger.financial_account_id = ? "
                        + "AND transaction_record.transaction_type = 'OPENING_BALANCE' "
                        + "AND entry.line_number = 1",
                (resultSet, rowNum) -> new String[] {
                        resultSet.getString(1),
                        resultSet.getString(2),
                        resultSet.getString(3),
                        resultSet.getString(4)
                },
                JdbcIdentityRepository.bytes(owner.tenantId()),
                JdbcIdentityRepository.bytes(UUID.fromString(accountId)));
        assertThat(result[0]).isEqualTo(expectedClass);
        assertThat(result[1]).isEqualTo(expectedClass.equals("ASSET") ? "DEBIT" : "CREDIT");
        assertThat(result[2]).isEqualTo(expectedSide);
        assertThat(new BigDecimal(result[3])).isEqualByComparingTo(new BigDecimal(expectedAmount));
    }

    private JsonNode getAccount(TestUser user, String accountId, int expectedStatus) throws Exception {
        MvcResult result = mockMvc.perform(get("/api/v1/accounts/" + accountId)
                        .with(user(user.principal())))
                .andExpect(status().is(expectedStatus))
                .andReturn();
        if (expectedStatus == 404) {
            return objectMapper.createObjectNode();
        }
        return objectMapper.readTree(result.getResponse().getContentAsString());
    }

    private static String validAccount(String name, String currency, String balance) {
        return "{\"name\":\"" + name + "\",\"type\":\"CASH_WALLET\","
                + "\"providerName\":null,\"currency\":\"" + currency + "\","
                + "\"currentBalance\":" + balance + ",\"includeInTracking\":true}";
    }

    private static UUID uuid(byte[] bytes) {
        ByteBuffer buffer = ByteBuffer.wrap(bytes);
        return new UUID(buffer.getLong(), buffer.getLong());
    }

    private record TestUser(UUID tenantId, FinwatchUserPrincipal principal) {
    }
}
