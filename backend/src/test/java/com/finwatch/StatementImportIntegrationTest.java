package com.finwatch;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.finwatch.identity.application.FinwatchUserPrincipal;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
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
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static com.finwatch.identity.infrastructure.JdbcIdentityRepository.bytes;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@AutoConfigureMockMvc
class StatementImportIntegrationTest {
    private static final String IMPORTS = "/api/v1/statement-imports";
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
    void recordsTheChosenLinesAndUpdatesTheBalance() throws Exception {
        String account = createAccount(owner, "GHS", "100", "ASSET");
        String food = createCategory(owner, "EXPENSE", "Food");

        JsonNode result = json(record(owner, account, false,
                line("INCOME", "250.50", DATE, "a", null), line("EXPENSE", "20.25", DATE.plusDays(1), "b", food)), 200);

        assertThat(result.path("imported").asInt()).isEqualTo(2);
        assertThat(result.path("skipped").asInt()).isZero();
        assertThat(result.path("balance").asText()).isEqualTo("330.25");
        assertThat(balance(account)).isEqualByComparingTo("330.25");
        JsonNode items = history(account);
        assertThat(items.findValuesAsText("description")).containsSubsequence("Line b", "Line a");
        assertThat(items.get(1).path("categoryName").asText()).isEqualTo("Food");
        assertThat(items.get(1).path("reversible").asBoolean()).isTrue();
        assertThat(count("SELECT COUNT(*) FROM ledger_audit_events WHERE action = 'STATEMENT_IMPORTED' "
                + "AND tenant_id = ?", bytes(owner.tenantId()))).isEqualTo(1);
    }

    @Test
    void theSameLineIsNeverRecordedTwice() throws Exception {
        String account = createAccount(owner, "GHS", "0", "ASSET");
        json(record(owner, account, false, line("INCOME", "10", DATE, "a", null)), 200);

        // The second statement overlaps the first, and the person renamed the line this time.
        JsonNode result = json(record(owner, account, false,
                line("INCOME", "10", DATE, "a", null).replace("Line a", "Renamed"),
                line("INCOME", "5", DATE, "b", null)), 200);

        assertThat(result.path("imported").asInt()).isEqualTo(1);
        assertThat(result.path("skipped").asInt()).isEqualTo(1);
        assertThat(balance(account)).isEqualByComparingTo("15");
        String second = createAccount(owner, "GHS", "0", "ASSET");
        assertThat(json(record(owner, second, false, line("INCOME", "10", DATE, "a", null)), 200)
                .path("imported").asInt()).as("another account has its own lines").isEqualTo(1);
    }

    @Test
    void keepingTheBalanceCorrectsWhatThePersonStartedWith() throws Exception {
        String asset = createAccount(owner, "GHS", "500", "ASSET");
        String debt = createAccount(owner, "GHS", "200", "LIABILITY");
        for (String account : List.of(asset, debt)) {
            BigDecimal before = balance(account);
            JsonNode result = json(record(owner, account, true,
                    line("EXPENSE", "80", DATE.plusDays(3), "b", null), line("INCOME", "50", DATE, "a", null)), 200);

            assertThat(result.path("imported").asInt()).isEqualTo(2);
            assertThat(balance(account)).isEqualByComparingTo(before);
            JsonNode correction = history(account).get(2);
            assertThat(correction.path("type").asText()).isEqualTo("BALANCE_ADJUSTMENT");
            assertThat(correction.path("amount").asText()).isEqualTo("30");
            assertThat(correction.path("direction").asText()).isEqualTo("IN");
            assertThat(correction.path("occurredOn").asText()).isEqualTo(DATE.toString());
            assertThat(correction.path("reversible").asBoolean()).isFalse();

            json(record(owner, account, true, line("INCOME", "50", DATE, "a", null)), 200);
            assertThat(balance(account)).as("nothing new, so nothing to correct").isEqualByComparingTo(before);
        }
        assertThat(count("SELECT COUNT(*) FROM financial_transactions WHERE transaction_type = 'BALANCE_ADJUSTMENT' "
                + "AND tenant_id = ?", bytes(owner.tenantId()))).isEqualTo(2);
    }

    @Test
    void aStatementIsRecordedWholeOrNotAtAll() throws Exception {
        String account = createAccount(owner, "GHS", "100", "ASSET");
        String salary = createCategory(owner, "INCOME", "Salary");

        for (String bad : List.of(
                line("EXPENSE", "5", LocalDate.now(ZoneOffset.UTC).plusDays(5), "b", null),
                line("EXPENSE", "5", DATE, "b", salary),
                line("EXPENSE", "0", DATE, "b", null),
                line("TRANSFER", "5", DATE, "b", null),
                line("EXPENSE", "5", DATE, "", null))) {
            json(record(owner, account, false, line("INCOME", "10", DATE, "a", null), bad), 400);
        }
        json(send(owner, post(IMPORTS), body(account, "USD", false, line("INCOME", "10", DATE, "a", null))), 400);
        json(record(owner, account, false), 400);
        String[] tooMany = new String[501];
        for (int index = 0; index < tooMany.length; index++) {
            tooMany[index] = line("INCOME", "1", DATE, "n" + index, null);
        }
        json(record(owner, account, false, tooMany), 400);

        assertThat(balance(account)).isEqualByComparingTo("100");
        assertThat(history(account)).hasSize(1);
    }

    @Test
    void checkFindsImportedLinesAndLikelyDuplicates() throws Exception {
        String account = createAccount(owner, "GHS", "100", "ASSET");
        String savings = createAccount(owner, "GHS", "0", "ASSET");
        json(record(owner, account, false, line("EXPENSE", "20", DATE, "a", null)), 200);
        json(send(owner, post("/api/v1/transactions").header("Idempotency-Key", key()),
                "{\"type\":\"EXPENSE\",\"accountId\":\"" + account + "\",\"amount\":7.5,\"currency\":\"GHS\","
                        + "\"description\":\"Typed by hand\",\"occurredOn\":\"" + DATE + "\"}"), 201);
        json(send(owner, post("/api/v1/transfers").header("Idempotency-Key", key()),
                "{\"sourceAccountId\":\"" + account + "\",\"destinationAccountId\":\"" + savings
                        + "\",\"amount\":30,\"currency\":\"GHS\",\"occurredOn\":\"" + DATE + "\"}"), 201);

        JsonNode result = json(send(owner, post(IMPORTS + "/check"), body(account, "GHS", false,
                line("EXPENSE", "20", DATE, "a", null),
                line("EXPENSE", "20.00", DATE, "a second one", null),
                line("EXPENSE", "7.50", DATE, "c", null),
                line("EXPENSE", "7.50", DATE, "c again", null),
                line("EXPENSE", "30", DATE, "d", null),
                line("INCOME", "7.50", DATE, "e", null))), 200);

        assertThat(objectMapper.convertValue(result.path("statuses"), List.class)).isEqualTo(List.of(
                "IMPORTED", "NEW", "POSSIBLE_DUPLICATE", "NEW", "POSSIBLE_DUPLICATE", "NEW"));
        assertThat(balance(account)).isEqualByComparingTo("42.5");
    }

    @Test
    void anotherPersonsAccountCannotBeReadOrChanged() throws Exception {
        String account = createAccount(owner, "GHS", "100", "ASSET");
        String line = line("INCOME", "10", DATE, "a", null);

        json(record(other, account, false, line), 404);
        json(send(other, post(IMPORTS + "/check"), body(account, "GHS", false, line)), 404);
        assertThat(mockMvc.perform(post(IMPORTS).with(csrf()).contentType(APPLICATION_JSON)
                .content(body(account, "GHS", false, line))).andReturn().getResponse().getStatus()).isEqualTo(401);
        assertThat(balance(account)).isEqualByComparingTo("100");
    }

    @Test
    void theSameStatementSentTwiceAtOnceIsRecordedOnce() throws Exception {
        String account = createAccount(owner, "GHS", "0", "ASSET");
        ExecutorService threads = Executors.newFixedThreadPool(2);
        try {
            Callable<Integer> send = () -> json(record(owner, account, false,
                    line("INCOME", "10", DATE, "a", null), line("INCOME", "20", DATE, "b", null)), 200)
                    .path("imported").asInt();
            List<Integer> imported = new ArrayList<>();
            for (Future<Integer> result : threads.invokeAll(List.of(send, send))) {
                imported.add(result.get());
            }
            assertThat(imported).containsExactlyInAnyOrder(0, 2);
        } finally {
            threads.shutdownNow();
        }
        assertThat(balance(account)).isEqualByComparingTo("30");
    }

    @Test
    void deletingAnImportPutsEverythingBackAsItWas() throws Exception {
        for (String accountClass : List.of("ASSET", "LIABILITY")) {
            for (boolean keepBalance : List.of(true, false)) {
                String account = createAccount(owner, "GHS", "500", accountClass);
                JsonNode before = history(account);
                JsonNode chart = json(read(owner, "/api/v1/dashboard?from=" + DATE + "&to=" + LocalDate.now(ZoneOffset.UTC)), 200);
                String[] lines = {line("EXPENSE", "80", DATE.plusDays(3), "b", null), line("INCOME", "50", DATE, "a", null)};
                json(record(owner, account, keepBalance, lines), 200);
                BigDecimal imported = balance(account);

                JsonNode listed = imports(owner);
                assertThat(listed).hasSize(1);
                JsonNode item = listed.get(0);
                assertThat(item.path("accountId").asText()).isEqualTo(account);
                assertThat(item.path("count").asInt()).isEqualTo(2);
                assertThat(item.path("from").asText()).isEqualTo(DATE.toString());
                assertThat(item.path("to").asText()).isEqualTo(DATE.plusDays(3).toString());
                assertThat(new BigDecimal(item.path("balance").asText())).isEqualByComparingTo(imported);
                assertThat(item.path("balanceAfterRemoval").asText()).isEqualTo("500");

                JsonNode removed = json(remove(owner, item.path("id").asText()), 200);
                assertThat(removed.path("removed").asInt()).isEqualTo(2);
                assertThat(removed.path("balance").asText()).isEqualTo("500");
                assertThat(balance(account)).isEqualByComparingTo("500");
                assertThat(history(account)).isEqualTo(before);
                assertThat(json(read(owner, "/api/v1/dashboard?from=" + DATE + "&to=" + LocalDate.now(ZoneOffset.UTC)), 200)).as("totals and past balances").isEqualTo(chart);
                assertThat(imports(owner)).isEmpty();
                assertThat(count("SELECT COALESCE(SUM(IF(entry.side = 'DEBIT', entry.amount, -entry.amount)), 0) "
                        + "FROM ledger_entries entry JOIN ledger_accounts ledger ON ledger.id = entry.ledger_account_id "
                        + "JOIN financial_transactions record ON record.id = entry.transaction_id "
                        + "WHERE ledger.financial_account_id = ? AND record.occurred_at BETWEEN ? AND ?",
                        bytes(UUID.fromString(account)), DATE, DATE.plusDays(4))).as("cancelled on the same days").isZero();

                assertThat(json(remove(owner, item.path("id").asText()), 200).path("removed").asInt())
                        .as("asking again changes nothing").isZero();
                assertThat(balance(account)).isEqualByComparingTo("500");
            }
        }
    }

    @Test
    void aDeletedStatementCanBeImportedAgainAsOftenAsNeeded() throws Exception {
        String account = createAccount(owner, "GHS", "0", "ASSET");
        String line = line("INCOME", "10", DATE, "a", null);
        for (int round = 0; round < 3; round++) {
            assertThat(status(account, line)).isEqualTo("NEW");
            assertThat(json(record(owner, account, false, line), 200).path("imported").asInt()).isEqualTo(1);
            assertThat(status(account, line)).isEqualTo("IMPORTED");
            assertThat(json(record(owner, account, false, line), 200).path("skipped").asInt()).isEqualTo(1);
            assertThat(balance(account)).isEqualByComparingTo("10");
            json(remove(owner, imports(owner).get(0).path("id").asText()), 200);
            assertThat(balance(account)).isZero();
        }
    }

    @Test
    void deletingOneImportLeavesEverythingElse() throws Exception {
        String account = createAccount(owner, "GHS", "100", "ASSET");
        String second = createAccount(owner, "GHS", "0", "ASSET");
        json(record(owner, account, true, line("INCOME", "10", DATE, "a", null)), 200);
        json(record(owner, second, false, line("INCOME", "3", DATE, "a", null)), 200);
        json(record(owner, account, true, line("INCOME", "20", DATE, "b", null), line("EXPENSE", "4", DATE, "c", null)), 200);
        json(send(owner, post("/api/v1/transactions").header("Idempotency-Key", key()),
                "{\"type\":\"EXPENSE\",\"accountId\":\"" + account + "\",\"amount\":7,\"currency\":\"GHS\","
                        + "\"description\":\"Typed by hand\",\"occurredOn\":\"" + DATE + "\"}"), 201);

        JsonNode listed = imports(owner);
        assertThat(listed.findValuesAsText("count")).as("newest first").containsExactly("2", "1", "1");
        json(remove(owner, listed.get(0).path("id").asText()), 200);

        assertThat(balance(account)).isEqualByComparingTo("93");
        assertThat(balance(second)).isEqualByComparingTo("3");
        assertThat(history(account).findValuesAsText("description")).containsExactlyInAnyOrder(
                "Typed by hand", "Line a", "Starting balance corrected for imported statement", "Opening balance for Wallet");
        assertThat(imports(owner)).hasSize(2);
    }

    @Test
    void aLineReversedByHandIsNotReversedTwice() throws Exception {
        String account = createAccount(owner, "GHS", "100", "ASSET");
        json(record(owner, account, true, line("INCOME", "10", DATE, "a", null), line("EXPENSE", "4", DATE, "b", null)), 200);
        JsonNode line = json(read(owner, "/api/v1/transactions?type=INCOME&accountId=" + account), 200)
                .path("items").get(0);
        json(send(owner, post("/api/v1/transactions/" + line.path("id").asText() + "/reversal")
                .header("Idempotency-Key", key()), null), 201);

        JsonNode item = imports(owner).get(0);
        assertThat(item.path("count").asInt()).isEqualTo(1);
        assertThat(item.path("balanceAfterRemoval").asText()).isEqualTo("100");
        assertThat(json(remove(owner, item.path("id").asText()), 200).path("removed").asInt()).isEqualTo(1);
        assertThat(balance(account)).isEqualByComparingTo("100");
    }

    @Test
    void anImportIsDeletedOnlyByItsOwner() throws Exception {
        String account = createAccount(owner, "GHS", "100", "ASSET");
        json(record(owner, account, false, line("INCOME", "10", DATE, "a", null)), 200);
        String id = imports(owner).get(0).path("id").asText();

        assertThat(imports(other)).isEmpty();
        json(remove(other, id), 404);
        json(remove(owner, UUID.randomUUID().toString()), 404);
        assertThat(mockMvc.perform(delete(IMPORTS + "/" + id).with(csrf())).andReturn().getResponse().getStatus())
                .isEqualTo(401);
        assertThat(mockMvc.perform(delete(IMPORTS + "/" + id).with(user(owner))).andReturn().getResponse().getStatus())
                .isEqualTo(403);
        assertThat(balance(account)).isEqualByComparingTo("110");
    }

    @Test
    void anImportCanBeDeletedAfterItsAccountWasRemoved() throws Exception {
        for (boolean keepBalance : List.of(true, false)) {
            String account = createAccount(owner, "GHS", "100", "ASSET");
            JsonNode before = history(account);
            String[] lines = {line("INCOME", "10", DATE, "a", null), line("EXPENSE", "150", DATE, "b", null)};
            json(record(owner, account, keepBalance, lines), 200);
            assertThat(imports(owner).get(0).path("accountRemoved").asBoolean()).isFalse();
            assertThat(send(owner, delete("/api/v1/accounts/" + account), null).getStatus()).isEqualTo(204);

            JsonNode item = imports(owner).get(0);
            assertThat(item.path("accountRemoved").asBoolean()).isTrue();
            assertThat(item.path("balanceAfterRemoval").asText()).isEqualTo("100");
            JsonNode line = json(read(owner, "/api/v1/transactions?type=INCOME&accountId=" + account), 200)
                    .path("items").get(0);
            json(send(owner, post("/api/v1/transactions/" + line.path("id").asText() + "/reversal")
                    .header("Idempotency-Key", key()), null), 409);
            json(record(owner, account, keepBalance, line("INCOME", "1", DATE, "new", null)), 409);

            assertThat(json(remove(owner, item.path("id").asText()), 200).path("removed").asInt()).isEqualTo(2);
            assertThat(imports(owner)).isEmpty();
            assertThat(json(read(owner, "/api/v1/accounts/" + account), 200).path("status").asText())
                    .as("the account stays removed").isEqualTo("ARCHIVED");
            json(send(owner, post("/api/v1/accounts/" + account + "/restore"), null), 200);
            assertThat(balance(account)).isEqualByComparingTo("100");
            assertThat(history(account).findValuesAsText("description"))
                    .isEqualTo(before.findValuesAsText("description"));
        }
    }

    @Test
    void deletingTheSameImportTwiceAtOnceTakesItBackOnce() throws Exception {
        String account = createAccount(owner, "GHS", "0", "ASSET");
        json(record(owner, account, false,
                line("INCOME", "10", DATE, "a", null), line("INCOME", "20", DATE, "b", null)), 200);
        String id = imports(owner).get(0).path("id").asText();
        ExecutorService threads = Executors.newFixedThreadPool(2);
        try {
            Callable<Integer> remove = () -> json(remove(owner, id), 200).path("removed").asInt();
            List<Integer> removed = new ArrayList<>();
            for (Future<Integer> result : threads.invokeAll(List.of(remove, remove))) {
                removed.add(result.get());
            }
            assertThat(removed).containsExactlyInAnyOrder(0, 2);
        } finally {
            threads.shutdownNow();
        }
        assertThat(balance(account)).isZero();
    }

    private JsonNode imports(FinwatchUserPrincipal principal) throws Exception {
        return json(read(principal, IMPORTS), 200);
    }

    private MockHttpServletResponse remove(FinwatchUserPrincipal principal, String importId) throws Exception {
        return send(principal, delete(IMPORTS + "/" + importId), null);
    }

    private String status(String account, String line) throws Exception {
        return json(send(owner, post(IMPORTS + "/check"), body(account, "GHS", false, line)), 200)
                .path("statuses").get(0).asText();
    }

    private MockHttpServletResponse record(
            FinwatchUserPrincipal principal, String account, boolean keepBalance, String... lines) throws Exception {
        return send(principal, post(IMPORTS), body(account, "GHS", keepBalance, lines));
    }

    private static String body(String account, String currency, boolean keepBalance, String... lines) {
        return "{\"accountId\":\"" + account + "\",\"currency\":\"" + currency + "\",\"keepBalance\":" + keepBalance
                + ",\"lines\":[" + String.join(",", lines) + "]}";
    }

    private static String line(String type, String amount, LocalDate day, String source, String category) {
        return "{\"type\":\"" + type + "\",\"amount\":\"" + amount + "\",\"occurredOn\":\"" + day
                + "\",\"source\":\"" + source + "\",\"description\":\"Line " + source + "\",\"categoryId\":"
                + (category == null ? "null" : "\"" + category + "\"") + "}";
    }

    private JsonNode history(String account) throws Exception {
        return json(read(owner, "/api/v1/transactions?accountId=" + account), 200).path("items");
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

    private JsonNode json(MockHttpServletResponse response, int expectedStatus) throws Exception {
        String content = response.getContentAsString(StandardCharsets.UTF_8);
        assertThat(response.getStatus()).as(content).isEqualTo(expectedStatus);
        return objectMapper.readTree(content);
    }

    private BigDecimal balance(String account) {
        return jdbcTemplate.queryForObject("SELECT current_balance FROM financial_accounts WHERE id = ?",
                BigDecimal.class, bytes(UUID.fromString(account)));
    }

    private long count(String sql, Object... parameters) {
        Long value = jdbcTemplate.queryForObject(sql, Long.class, parameters);
        return value == null ? 0 : value;
    }

    private static String key() {
        return UUID.randomUUID().toString();
    }
}
