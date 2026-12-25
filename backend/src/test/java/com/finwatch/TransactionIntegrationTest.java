package com.finwatch;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.finwatch.identity.application.FinwatchUserPrincipal;
import com.finwatch.ledger.application.RecordTransactionCommand;
import com.finwatch.ledger.application.TransactionException;
import com.finwatch.ledger.application.TransactionService;
import com.finwatch.ledger.application.TransactionService.RecordedTransaction;
import com.finwatch.ledger.domain.TransactionType;
import org.junit.jupiter.api.AfterEach;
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
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static com.finwatch.identity.infrastructure.JdbcIdentityRepository.bytes;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@AutoConfigureMockMvc
class TransactionIntegrationTest {
    private static final String TRANSACTIONS = "/api/v1/transactions";
    private static final String CATEGORIES = "/api/v1/transaction-categories";
    private static final LocalDate DATE = LocalDate.of(2026, 3, 14);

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
    private TransactionService transactionService;

    private FinwatchUserPrincipal owner;
    private FinwatchUserPrincipal other;

    @BeforeEach
    void createUsers() {
        owner = createUser("owner");
        other = createUser("other");
    }

    @AfterEach
    void everyBalanceMatchesItsLedgerAndNoDraftIsLeftBehind() {
        assertThat(count("SELECT COUNT(*) FROM v_ledger_balance_reconciliation WHERE difference <> 0")).isZero();
        assertThat(count("SELECT COUNT(*) FROM financial_transactions WHERE status <> 'POSTED'")).isZero();
    }

    @Test
    void incomeAndExpenseUpdateTheBalanceAndPostBalancedEntries() throws Exception {
        String account = createAccount(owner, "GHS", "100.10", "ASSET");
        String salary = createCategory(owner, "INCOME", "Salary");

        JsonNode income = json(record(owner, key(), body("INCOME", account, "50.00000001", "GHS", salary)), 201);
        JsonNode expense = json(record(owner, key(), body("EXPENSE", account, "20.20", "GHS", null)), 201);

        assertThat(balance(account)).isEqualByComparingTo("129.90000001");
        assertThat(income.path("amount").isTextual()).isTrue();
        assertThat(income.path("amount").asText()).isEqualTo("50.00000001");
        assertThat(income.path("direction").asText()).isEqualTo("IN");
        assertThat(income.path("categoryName").asText()).isEqualTo("Salary");
        assertThat(income.path("occurredOn").asText()).isEqualTo("2026-03-14");
        assertThat(income.path("reversible").asBoolean()).isTrue();
        assertThat(expense.path("direction").asText()).isEqualTo("OUT");
        assertThat(expense.path("categoryId").isNull()).isTrue();
        assertThat(entries(income)).containsExactly("ASSET DEBIT 50.00000001", "INCOME CREDIT 50.00000001");
        assertThat(entries(expense)).containsExactly("EXPENSE DEBIT 20.20000000", "ASSET CREDIT 20.20000000");
        assertThat(count("SELECT COUNT(*) FROM ledger_audit_events WHERE action = 'TRANSACTION_POSTED' "
                + "AND tenant_id = ? AND actor_id = ?", bytes(owner.tenantId()), bytes(owner.userId()))).isEqualTo(2);
    }

    @Test
    void spendingOnALiabilityIncreasesWhatIsOwedAndIncomeReducesIt() throws Exception {
        String card = createAccount(owner, "GHS", "200", "LIABILITY");

        json(record(owner, key(), body("EXPENSE", card, "30", "GHS", null)), 201);
        assertThat(balance(card)).isEqualByComparingTo("230");
        json(record(owner, key(), body("INCOME", card, "80", "GHS", null)), 201);
        assertThat(balance(card)).isEqualByComparingTo("150");
    }

    @Test
    void repeatingASubmissionReturnsTheFirstResultWithoutPostingAgain() throws Exception {
        String account = createAccount(owner, "GHS", "0", "ASSET");
        String key = key();
        JsonNode first = json(record(owner, key, body("INCOME", account, "10.50", "GHS", null)), 201);

        JsonNode repeated = json(record(owner, key, body("INCOME", account, "\"10.5000\"", "GHS", null)), 200);

        assertThat(repeated.path("id")).isEqualTo(first.path("id"));
        assertThat(balance(account)).isEqualByComparingTo("10.50");
        JsonNode conflict = json(record(owner, key, body("INCOME", account, "11", "GHS", null)), 409);
        assertThat(conflict.path("detail").asText()).contains("already used");
        assertThat(balance(account)).isEqualByComparingTo("10.50");

        json(send(owner, patch("/api/v1/accounts/" + account + "/status"), "{\"status\":\"INACTIVE\"}"), 200);
        assertThat(json(record(owner, key, body("INCOME", account, "10.50", "GHS", null)), 200).path("id"))
                .isEqualTo(first.path("id"));
    }

    @Test
    void idempotencyKeysAreRequiredWellFormedAndSeparateForEachTenant() throws Exception {
        String account = createAccount(owner, "GHS", "0", "ASSET");
        String otherAccount = createAccount(other, "GHS", "0", "ASSET");
        String key = key();

        json(send(owner, post(TRANSACTIONS), body("INCOME", account, "1", "GHS", null)), 400);
        json(record(owner, "short", body("INCOME", account, "1", "GHS", null)), 400);
        json(record(owner, "opening-balance:" + account, body("INCOME", account, "1", "GHS", null)), 400);
        json(record(owner, key, body("INCOME", account, "1", "GHS", null)), 201);
        json(record(other, key, body("INCOME", otherAccount, "2", "GHS", null)), 201);

        assertThat(balance(account)).isEqualByComparingTo("1");
        assertThat(balance(otherAccount)).isEqualByComparingTo("2");
    }

    @Test
    void simultaneousDuplicatesPostOnce() throws Exception {
        String account = createAccount(owner, "GHS", "0", "ASSET");
        String key = key();

        List<Object> results = runTogether(8, attempt -> transactionService.record(command(account, key, "25")));

        assertThat(results).allSatisfy(result -> assertThat(result).isInstanceOf(RecordedTransaction.class));
        assertThat(results.stream().filter(result -> !((RecordedTransaction) result).replayed())).hasSize(1);
        assertThat(results.stream().map(result -> ((RecordedTransaction) result).transaction().id()).distinct())
                .hasSize(1);
        assertThat(balance(account)).isEqualByComparingTo("25");
    }

    @Test
    void simultaneousDifferentTransactionsAllReachTheBalance() throws Exception {
        String account = createAccount(owner, "GHS", "0", "ASSET");

        List<Object> results = runTogether(10, attempt -> transactionService.record(command(account, key(), "0.1")));

        assertThat(results).allSatisfy(result -> assertThat(result).isInstanceOf(RecordedTransaction.class));
        assertThat(balance(account)).isEqualByComparingTo("1.0");
    }

    @Test
    void reversalRestoresTheBalanceAndKeepsTheOriginalUnchanged() throws Exception {
        String account = createAccount(owner, "GHS", "100", "ASSET");
        String food = createCategory(owner, "EXPENSE", "Food");
        JsonNode expense = json(record(owner, key(), body("EXPENSE", account, "40", "GHS", food)), 201);
        String key = key();

        JsonNode reversal = json(reverse(owner, key, expense), 201);

        assertThat(balance(account)).isEqualByComparingTo("100");
        assertThat(reversal.path("type").asText()).isEqualTo("REVERSAL");
        assertThat(reversal.path("direction").asText()).isEqualTo("IN");
        assertThat(reversal.path("categoryName").asText()).isEqualTo("Food");
        assertThat(reversal.path("reversalOfTransactionId")).isEqualTo(expense.path("id"));
        assertThat(reversal.path("reversible").asBoolean()).isFalse();
        assertThat(entries(reversal)).containsExactly("EXPENSE CREDIT 40.00000000", "ASSET DEBIT 40.00000000");

        JsonNode original = json(read(owner, TRANSACTIONS + "/" + expense.path("id").asText()), 200);
        assertThat(original.path("amount").asText()).isEqualTo("40");
        assertThat(original.path("description")).isEqualTo(expense.path("description"));
        assertThat(original.path("reversedByTransactionId")).isEqualTo(reversal.path("id"));
        assertThat(original.path("reversible").asBoolean()).isFalse();

        assertThat(json(reverse(owner, key, expense), 200).path("id")).isEqualTo(reversal.path("id"));
        json(reverse(owner, key(), expense), 409);
        json(reverse(owner, key(), reversal), 409);
        assertThat(balance(account)).isEqualByComparingTo("100");
        assertThatThrownBy(() -> jdbcTemplate.update(
                "UPDATE financial_transactions SET description = 'changed' WHERE id = ?", idBytes(expense)))
                .isInstanceOf(DataAccessException.class);
    }

    @Test
    void simultaneousReversalsReverseOnce() throws Exception {
        String account = createAccount(owner, "GHS", "0", "ASSET");
        UUID income = transactionService.record(command(account, key(), "70")).transaction().id();

        List<Object> results = runTogether(6, attempt ->
                transactionService.reverse(owner.tenantId(), owner.userId(), key(), income));

        assertThat(results.stream().filter(RecordedTransaction.class::isInstance)).hasSize(1);
        assertThat(results.stream().filter(TransactionException.class::isInstance)).hasSize(5);
        assertThat(balance(account)).isEqualByComparingTo("0");
    }

    @Test
    void openingBalancesAppearInHistoryButCannotBeReversed() throws Exception {
        String account = createAccount(owner, "GHS", "15", "ASSET");
        JsonNode opening = history(owner, "?accountId=" + account).path("items").get(0);

        assertThat(opening.path("type").asText()).isEqualTo("OPENING_BALANCE");
        assertThat(opening.path("reversible").asBoolean()).isFalse();
        json(reverse(owner, key(), opening), 409);
    }

    @Test
    void anotherTenantCannotSeeUseOrReverseAnything() throws Exception {
        String account = createAccount(owner, "GHS", "100", "ASSET");
        String category = createCategory(owner, "EXPENSE", "Rent");
        JsonNode expense = json(record(owner, key(), body("EXPENSE", account, "10", "GHS", category)), 201);
        String otherAccount = createAccount(other, "GHS", "0", "ASSET");

        json(record(other, key(), body("INCOME", account, "1", "GHS", null)), 404);
        json(record(other, key(), body("EXPENSE", otherAccount, "1", "GHS", category)), 404);
        json(reverse(other, key(), expense), 404);
        json(read(other, TRANSACTIONS + "/" + expense.path("id").asText()), 404);
        json(read(other, TRANSACTIONS + "?accountId=" + account), 404);
        json(send(other, delete(CATEGORIES + "/" + category), null), 404);
        assertThat(history(other, "").path("totalItems").asInt()).isZero();
        assertThat(json(read(other, CATEGORIES), 200)).isEmpty();

        assertThat(balance(account)).isEqualByComparingTo("90");
        assertThat(balance(otherAccount)).isEqualByComparingTo("0");
        assertThat(json(read(owner, CATEGORIES), 200)).hasSize(1);
    }

    @Test
    void invalidRequestsAreRejectedWithoutPosting() throws Exception {
        String account = createAccount(owner, "GHS", "5", "ASSET");
        String income = createCategory(owner, "INCOME", "Gifts");
        String removed = createCategory(owner, "EXPENSE", "Old");
        json(send(owner, delete(CATEGORIES + "/" + removed), null), 204);
        String future = LocalDate.now(ZoneOffset.UTC).plusDays(3).toString();

        for (String amount : List.of("0", "-1", "1.000000001", "12345678901234567", "\"abc\"", "null")) {
            json(record(owner, key(), body("INCOME", account, amount, "GHS", null)), 400);
        }
        json(record(owner, key(), body("INCOME", account, "1", "USD", null)), 400);
        json(record(owner, key(), body("TRANSFER", account, "1", "GHS", null)), 400);
        json(record(owner, key(), body("EXPENSE", account, "1", "GHS", income)), 400);
        json(record(owner, key(), body("EXPENSE", account, "1", "GHS", removed)), 409);
        json(record(owner, key(), body("INCOME", account, "1", "GHS", null).replace("2026-03-14", future)), 400);
        json(record(owner, key(), body("INCOME", account, "1", "GHS", null).replace("Test entry", " ")), 400);
        json(record(owner, key(), body("INCOME", UUID.randomUUID().toString(), "1", "GHS", null)), 404);
        json(send(owner, patch("/api/v1/accounts/" + account + "/status"), "{\"status\":\"INACTIVE\"}"), 200);
        json(record(owner, key(), body("INCOME", account, "1", "GHS", null)), 409);

        assertThat(balance(account)).isEqualByComparingTo("5");
        assertThat(history(owner, "").path("totalItems").asInt()).isEqualTo(1);
    }

    @Test
    void aFailureAfterPostingRollsEverythingBack() throws Exception {
        String account = createAccount(owner, "GHS", "9999999999999999", "ASSET");
        long audits = count("SELECT COUNT(*) FROM ledger_audit_events");

        JsonNode problem = json(record(owner, key(), body("INCOME", account, "1", "GHS", null)), 400);

        assertThat(problem.path("detail").asText()).contains("too large");
        assertThat(balance(account)).isEqualByComparingTo("9999999999999999");
        assertThat(history(owner, "").path("totalItems").asInt()).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM ledger_audit_events")).isEqualTo(audits);
    }

    @Test
    void historyIsNewestFirstPagedAndFiltered() throws Exception {
        String first = createAccount(owner, "GHS", "0", "ASSET");
        String second = createAccount(owner, "USD", "0", "ASSET");
        json(record(owner, key(), body("INCOME", first, "1", "GHS", null).replace("-14", "-10")), 201);
        json(record(owner, key(), body("EXPENSE", second, "2", "USD", null).replace("-14", "-12")), 201);
        json(record(owner, key(), body("INCOME", first, "3", "GHS", null).replace("-14", "-11")), 201);

        assertThat(amounts(history(owner, ""))).containsExactly("2", "3", "1");
        assertThat(amounts(history(owner, "?size=2"))).containsExactly("2", "3");
        assertThat(amounts(history(owner, "?size=2&page=1"))).containsExactly("1");
        assertThat(history(owner, "?size=2&page=1").path("totalItems").asInt()).isEqualTo(3);
        assertThat(amounts(history(owner, "?accountId=" + first))).containsExactly("3", "1");
        assertThat(amounts(history(owner, "?type=EXPENSE"))).containsExactly("2");
        json(read(owner, TRANSACTIONS + "?size=101"), 400);
        json(read(owner, TRANSACTIONS + "?page=-1"), 400);
    }

    @Test
    void categoriesAreUniqueRestorableAndKeptOnPastTransactions() throws Exception {
        String account = createAccount(owner, "GHS", "0", "ASSET");
        String category = createCategory(owner, "EXPENSE", "Transport");
        JsonNode expense = json(record(owner, key(), body("EXPENSE", account, "4", "GHS", category)), 201);

        json(send(owner, post(CATEGORIES), "{\"kind\":\"EXPENSE\",\"name\":\" transport \"}"), 409);
        json(send(owner, post(CATEGORIES), "{\"kind\":\"EXPENSE\",\"name\":\" \"}"), 400);
        createCategory(owner, "INCOME", "Transport");
        json(send(owner, delete(CATEGORIES + "/" + category), null), 204);

        assertThat(json(read(owner, CATEGORIES), 200)).hasSize(1);
        assertThat(json(read(owner, TRANSACTIONS + "/" + expense.path("id").asText()), 200)
                .path("categoryName").asText()).isEqualTo("Transport");
        assertThat(createCategory(owner, "EXPENSE", "Transport")).isEqualTo(category);
    }

    @Test
    void sessionsAndCsrfTokensAreRequired() throws Exception {
        assertThat(mockMvc.perform(get(TRANSACTIONS)).andReturn().getResponse().getStatus()).isEqualTo(401);
        assertThat(mockMvc.perform(get(CATEGORIES)).andReturn().getResponse().getStatus()).isEqualTo(401);
        assertThat(mockMvc.perform(post(TRANSACTIONS).with(user(owner)).contentType(APPLICATION_JSON).content("{}"))
                .andReturn().getResponse().getStatus()).isEqualTo(403);
    }

    private RecordTransactionCommand command(String account, String key, String amount) {
        return new RecordTransactionCommand(
                owner.tenantId(), owner.userId(), key, TransactionType.INCOME, UUID.fromString(account),
                new BigDecimal(amount), "GHS", null, "Concurrent income", DATE);
    }

    private static List<Object> runTogether(int count, ThrowingFunction action) throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(count);
        try {
            List<Future<Object>> futures = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                int attempt = i;
                Callable<Object> task = () -> {
                    start.await();
                    try {
                        return action.apply(attempt);
                    } catch (RuntimeException exception) {
                        return exception;
                    }
                };
                futures.add(executor.submit(task));
            }
            start.countDown();
            List<Object> results = new ArrayList<>();
            for (Future<Object> future : futures) {
                results.add(future.get());
            }
            return results;
        } finally {
            executor.shutdownNow();
        }
    }

    private interface ThrowingFunction {
        Object apply(int attempt);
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

    private String createAccount(FinwatchUserPrincipal owner, String currency, String balance, String accountClass)
            throws Exception {
        return json(send(owner, post("/api/v1/accounts"), "{\"name\":\"Wallet\",\"type\":\"CASH_WALLET\","
                + "\"accountClass\":\"" + accountClass + "\",\"currency\":\"" + currency + "\","
                + "\"currentBalance\":" + balance + ",\"includeInTracking\":true}"), 201).path("id").asText();
    }

    private String createCategory(FinwatchUserPrincipal owner, String kind, String name) throws Exception {
        return json(send(owner, post(CATEGORIES),
                "{\"kind\":\"" + kind + "\",\"name\":\"" + name + "\"}"), 201).path("id").asText();
    }

    private static String body(String type, String account, String amount, String currency, String category) {
        return "{\"type\":\"" + type + "\",\"accountId\":\"" + account + "\",\"amount\":" + amount
                + ",\"currency\":\"" + currency + "\",\"categoryId\":"
                + (category == null ? "null" : "\"" + category + "\"")
                + ",\"description\":\"Test entry\",\"occurredOn\":\"" + DATE + "\"}";
    }

    private MockHttpServletResponse record(FinwatchUserPrincipal principal, String key, String body)
            throws Exception {
        return send(principal, post(TRANSACTIONS).header("Idempotency-Key", key), body);
    }

    private MockHttpServletResponse reverse(FinwatchUserPrincipal principal, String key, JsonNode transaction)
            throws Exception {
        return send(principal, post(TRANSACTIONS + "/" + transaction.path("id").asText() + "/reversal")
                .header("Idempotency-Key", key), null);
    }

    private MockHttpServletResponse send(
            FinwatchUserPrincipal principal, MockHttpServletRequestBuilder request, String body) throws Exception {
        if (body != null) {
            request.contentType(APPLICATION_JSON).content(body);
        }
        return mockMvc.perform(request.with(user(principal)).with(csrf())).andReturn().getResponse();
    }

    private MockHttpServletResponse read(FinwatchUserPrincipal principal, String path) throws Exception {
        return mockMvc.perform(get(path).with(user(principal))).andReturn().getResponse();
    }

    private JsonNode history(FinwatchUserPrincipal principal, String query) throws Exception {
        return json(read(principal, TRANSACTIONS + query), 200);
    }

    private JsonNode json(MockHttpServletResponse response, int expectedStatus) throws Exception {
        String content = response.getContentAsString(StandardCharsets.UTF_8);
        assertThat(response.getStatus()).as(content).isEqualTo(expectedStatus);
        return objectMapper.readTree(content);
    }

    private static List<String> amounts(JsonNode history) {
        return history.path("items").findValuesAsText("amount");
    }

    private List<String> entries(JsonNode transaction) {
        return jdbcTemplate.query(
                "SELECT COALESCE(ledger.system_account_code, ledger.account_class) AS account, entry.side, entry.amount "
                        + "FROM ledger_entries entry JOIN ledger_accounts ledger ON ledger.id = entry.ledger_account_id "
                        + "WHERE entry.transaction_id = ? ORDER BY entry.line_number",
                (resultSet, rowNum) -> resultSet.getString("account") + " " + resultSet.getString("side") + " "
                        + resultSet.getBigDecimal("amount").toPlainString(),
                idBytes(transaction));
    }

    private BigDecimal balance(String account) {
        return jdbcTemplate.queryForObject("SELECT current_balance FROM financial_accounts WHERE id = ?",
                BigDecimal.class, bytes(UUID.fromString(account)));
    }

    private long count(String sql, Object... parameters) {
        Long value = jdbcTemplate.queryForObject(sql, Long.class, parameters);
        return value == null ? 0 : value;
    }

    private static byte[] idBytes(JsonNode transaction) {
        return bytes(UUID.fromString(transaction.path("id").asText()));
    }

    private static String key() {
        return UUID.randomUUID().toString();
    }
}
