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
import java.util.List;
import java.util.UUID;

import static com.finwatch.identity.infrastructure.JdbcIdentityRepository.bytes;
import static org.assertj.core.api.Assertions.assertThat;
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
class DashboardIntegrationTest {
    private static final String TRANSACTIONS = "/api/v1/transactions";
    private static final String GOALS = "/api/v1/savings-goals";
    private static final String DASHBOARD = "/api/v1/dashboard";
    private static final String ACCOUNTS = "/api/v1/accounts";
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
    void emptyTenantHasNoFigures() throws Exception {
        JsonNode dashboard = dashboard(owner, TODAY.minusDays(29), null);

        assertThat(dashboard.path("totalAccounts").asInt()).isZero();
        assertThat(dashboard.path("activeGoals").asInt()).isZero();
        assertThat(dashboard.path("currencies")).isEmpty();
        assertThat(dashboard.path("goals")).isEmpty();
    }

    @Test
    void accountWithoutTransactionsShowsItsBalanceAndZeroFlows() throws Exception {
        createAccount(owner, "GHS", "250.5", "ASSET");

        JsonNode ghs = only(dashboard(owner, TODAY, null));

        assertThat(ghs.path("balance").isTextual()).isTrue();
        assertThat(ghs.path("balance").asText()).isEqualTo("250.5");
        assertThat(ghs.path("income").asText()).isEqualTo("0");
        assertThat(ghs.path("expenses").asText()).isEqualTo("0");
        assertThat(ghs.path("netCashFlow").asText()).isEqualTo("0");
        assertThat(ghs.path("spending")).isEmpty();
        assertThat(ghs.path("series")).hasSize(1);
        assertThat(ghs.path("accounts").get(0).path("percent").asText()).isEqualTo("100");
    }

    @Test
    void addsUpIncomeExpensesAndSpendingExactly() throws Exception {
        String account = createAccount(owner, "GHS", "1000", "ASSET");
        String food = category("Food");
        record(account, "INCOME", "500.00000001", TODAY, null);
        record(account, "EXPENSE", "60", TODAY, food);
        record(account, "EXPENSE", "15.5", TODAY.minusDays(1), food);
        record(account, "EXPENSE", "24.5", TODAY.minusDays(2), null);

        JsonNode ghs = only(dashboard(owner, TODAY.minusDays(6), null));

        assertThat(ghs.path("income").asText()).isEqualTo("500.00000001");
        assertThat(ghs.path("expenses").asText()).isEqualTo("100");
        assertThat(ghs.path("netCashFlow").asText()).isEqualTo("400.00000001");
        assertThat(ghs.path("balance").asText()).isEqualTo("1400.00000001");
        assertThat(new BigDecimal(ghs.path("balance").asText())).isEqualByComparingTo(balance(account));
        JsonNode spending = ghs.path("spending");
        assertThat(spending.findValuesAsText("amount")).containsExactly("75.5", "24.5");
        assertThat(spending.findValuesAsText("percent")).containsExactly("75.5", "24.5");
        assertThat(spending.get(0).path("categoryName").asText()).isEqualTo("Food");
        assertThat(spending.get(1).path("categoryName").isNull()).isTrue();
        JsonNode series = ghs.path("series");
        assertThat(series).hasSize(7);
        assertThat(series.findValuesAsText("expenses")).containsExactly("0", "0", "0", "0", "24.5", "15.5", "60");
        // The figures equal what the ledger's own income and expense accounts hold.
        assertThat(systemBalance("INCOME")).isEqualByComparingTo("500.00000001");
        assertThat(systemBalance("EXPENSE")).isEqualByComparingTo("-100");
    }

    @Test
    void reversedTransactionsCountInNeitherPeriod() throws Exception {
        String account = createAccount(owner, "GHS", "100", "ASSET");
        String expense = record(account, "EXPENSE", "40", TODAY.minusDays(10), null);
        record(account, "EXPENSE", "5", TODAY.minusDays(10), null);
        json(send(owner, post(TRANSACTIONS + "/" + expense + "/reversal").header("Idempotency-Key", key()), null), 201);

        assertThat(only(dashboard(owner, TODAY.minusDays(29), null)).path("expenses").asText()).isEqualTo("5");
        JsonNode today = only(dashboard(owner, TODAY, null));
        assertThat(today.path("expenses").asText()).isEqualTo("0");
        assertThat(today.path("income").asText()).isEqualTo("0");
        assertThat(today.path("balance").asText()).isEqualTo("95");
    }

    @Test
    void candlesFollowTheTotalBalance() throws Exception {
        String account = createAccount(owner, "GHS", "1000", "ASSET");
        String savings = createAccount(owner, "GHS", "0", "ASSET");
        record(account, "INCOME", "200", TODAY.minusDays(3), null);
        record(account, "EXPENSE", "50", TODAY.minusDays(1), null);
        record(account, "INCOME", "20", TODAY.minusDays(1), null);
        json(send(owner, post("/api/v1/transfers").header("Idempotency-Key", key()),
                "{\"sourceAccountId\":\"" + account + "\",\"destinationAccountId\":\"" + savings
                        + "\",\"amount\":300,\"currency\":\"GHS\",\"occurredOn\":\"" + TODAY + "\"}"), 201);

        // The opening balance is what the person held before the first record, so it is not a rise.
        JsonNode ghs = only(dashboard(owner, TODAY.minusDays(6), null));
        assertThat(candles(ghs)).containsExactly(
                "1000 1200 1000 1200", "1200 1200 1200 1200", "1200 1200 1150 1170", "1170 1170 1170 1170");
        assertThat(ghs.path("candles").get(0).path("from").asText()).isEqualTo(TODAY.minusDays(3).toString());
        assertThat(candles(only(dashboard(owner, TODAY.minusDays(1), null))))
                .containsExactly("1200 1200 1150 1170", "1170 1170 1170 1170");
        assertThat(candles(only(dashboard(owner, TODAY.minusDays(6), TODAY.minusDays(1))))).isEmpty();
    }

    private static List<String> candles(JsonNode summary) {
        List<String> candles = new java.util.ArrayList<>();
        summary.path("candles").forEach(candle -> candles.add(String.join(" ",
                candle.path("open").asText(), candle.path("high").asText(),
                candle.path("low").asText(), candle.path("close").asText())));
        return candles;
    }

    @Test
    void savingsTransfersAreNeitherIncomeNorExpenses() throws Exception {
        String account = createAccount(owner, "GHS", "500", "ASSET");
        String goal = createGoal(account, "200");
        moveSavings(goal, "contributions", account, "120", TODAY);
        moveSavings(goal, "withdrawals", account, "20", TODAY);

        JsonNode dashboard = dashboard(owner, TODAY, null);
        JsonNode ghs = only(dashboard);

        assertThat(ghs.path("income").asText()).isEqualTo("0");
        assertThat(ghs.path("expenses").asText()).isEqualTo("0");
        assertThat(ghs.path("spending")).isEmpty();
        assertThat(ghs.path("balance").asText()).isEqualTo("400");
        assertThat(ghs.path("saved").asText()).isEqualTo("100");
        assertThat(dashboard.path("activeGoals").asInt()).isEqualTo(1);
        assertThat(dashboard.path("goals").get(0).path("percentComplete").asText()).isEqualTo("50");
        assertThat(json(read(owner, TRANSACTIONS + "?from=" + TODAY + "&type=TRANSFER"), 200)
                .path("totalItems").asInt()).isEqualTo(2);
    }

    @Test
    void everyFigureFollowsTheSelectedDates() throws Exception {
        String account = createAccount(owner, "GHS", "100", "ASSET");
        backdate(account, TODAY.minusDays(60));
        String goal = createGoal(account, "100");
        record(account, "INCOME", "50", TODAY.minusDays(40), null);
        record(account, "EXPENSE", "10", TODAY.minusDays(30), null);
        moveSavings(goal, "contributions", account, "30", TODAY.minusDays(20));
        record(account, "EXPENSE", "7", TODAY, null);

        JsonNode earlier = dashboard(owner, TODAY.minusDays(40), TODAY.minusDays(30));
        assertThat(only(earlier).path("income").asText()).isEqualTo("50");
        assertThat(only(earlier).path("expenses").asText()).isEqualTo("10");
        assertThat(only(earlier).path("saved").asText()).isEqualTo("0");
        assertThat(only(earlier).path("balance").asText()).isEqualTo("40");
        assertThat(earlier.path("goals")).isEmpty();
        assertThat(only(earlier).path("series")).hasSize(11);

        JsonNode middle = only(dashboard(owner, TODAY.minusDays(29), TODAY.minusDays(1)));
        assertThat(middle.path("expenses").asText()).isEqualTo("0");
        assertThat(middle.path("balance").asText()).isEqualTo("10");
        assertThat(middle.path("saved").asText()).isEqualTo("30");

        JsonNode all = only(dashboard(owner, TODAY.minusDays(89), null));
        assertThat(all.path("netCashFlow").asText()).isEqualTo("33");
        assertThat(all.path("balance").asText()).isEqualTo("103");
        assertThat(all.path("step").asText()).isEqualTo("WEEK");
        assertThat(only(dashboard(owner, TODAY.minusDays(80), TODAY.minusDays(70))).path("accounts")).isEmpty();

        assertThat(json(read(owner, TRANSACTIONS + "?from=" + TODAY.minusDays(40) + "&to=" + TODAY.minusDays(30)
                + "&trackedOnly=true"), 200).path("items").findValuesAsText("amount")).containsExactly("10", "50");
    }

    @Test
    void currenciesAreNeverAddedTogether() throws Exception {
        String first = createAccount(owner, "GHS", "100", "ASSET");
        createAccount(owner, "GHS", "300", "ASSET");
        String dollars = createAccount(owner, "USD", "70", "ASSET");
        record(first, "EXPENSE", "10", TODAY, null);
        record(dollars, "EXPENSE", "20", TODAY, null);

        JsonNode currencies = dashboard(owner, TODAY, null).path("currencies");

        assertThat(currencies.findValuesAsText("currency")).containsExactly("GHS", "USD");
        assertThat(currencies.get(0).path("balance").asText()).isEqualTo("390");
        assertThat(currencies.get(0).path("expenses").asText()).isEqualTo("10");
        assertThat(currencies.get(0).path("accounts").findValuesAsText("percent")).containsExactly("76.9", "23.1");
        assertThat(currencies.get(1).path("balance").asText()).isEqualTo("50");
        assertThat(currencies.get(1).path("expenses").asText()).isEqualTo("20");
    }

    @Test
    void excludedRemovedAndInactiveAccountsFollowTheTrackingRules() throws Exception {
        String kept = createAccount(owner, "GHS", "100", "ASSET");
        String excluded = createAccount(owner, "GHS", "900", "ASSET");
        String archived = createAccount(owner, "GHS", "0", "ASSET");
        String inactive = createAccount(owner, "GHS", "20", "ASSET");
        record(kept, "EXPENSE", "1", TODAY, null);
        record(excluded, "EXPENSE", "2", TODAY, null);
        record(archived, "INCOME", "4", TODAY, null);
        record(archived, "EXPENSE", "4", TODAY, null);
        json(send(owner, patch(ACCOUNTS + "/" + excluded + "/tracking"), "{\"includeInTracking\":false}"), 200);
        json(send(owner, patch(ACCOUNTS + "/" + inactive + "/status"), "{\"status\":\"INACTIVE\"}"), 200);
        assertThat(send(owner, delete(ACCOUNTS + "/" + archived), null).getStatus()).isEqualTo(204);

        JsonNode dashboard = dashboard(owner, TODAY, null);

        assertThat(dashboard.path("totalAccounts").asInt()).isEqualTo(3);
        assertThat(dashboard.path("activeAccounts").asInt()).isEqualTo(1);
        assertThat(dashboard.path("excludedAccounts").asInt()).isEqualTo(1);
        assertThat(only(dashboard).path("balance").asText()).isEqualTo("119");
        // What happened on a removed account still counts. Its balance does not.
        assertThat(only(dashboard).path("income").asText()).isEqualTo("4");
        assertThat(only(dashboard).path("expenses").asText()).isEqualTo("5");
        assertThat(only(dashboard).path("accounts")).hasSize(2);
        assertThat(json(read(owner, TRANSACTIONS + "?trackedOnly=true&type=EXPENSE"), 200)
                .path("totalItems").asInt()).isEqualTo(2);
        assertThat(json(read(owner, TRANSACTIONS + "?type=EXPENSE"), 200).path("totalItems").asInt()).isEqualTo(3);
    }

    @Test
    void moneyOwedLowersTheTotal() throws Exception {
        createAccount(owner, "GHS", "300", "ASSET");
        String loan = createAccount(owner, "GHS", "120", "LIABILITY");
        record(loan, "EXPENSE", "30", TODAY, null);

        JsonNode ghs = only(dashboard(owner, TODAY, null));

        assertThat(balance(loan)).isEqualByComparingTo("150");
        assertThat(ghs.path("balance").asText()).isEqualTo("150");
        assertThat(ghs.path("expenses").asText()).isEqualTo("30");
        assertThat(ghs.path("accounts").findValuesAsText("balance")).containsExactly("300", "-150");
        assertThat(ghs.path("accounts").get(0).path("percent").asText()).isEqualTo("100");
        assertThat(ghs.path("accounts").get(1).path("percent").isNull()).isTrue();
    }

    @Test
    void anotherTenantSeesNoneOfIt() throws Exception {
        String account = createAccount(owner, "GHS", "500", "ASSET");
        record(account, "EXPENSE", "50", TODAY, category("Food"));
        createGoal(account, "10");
        createAccount(other, "GHS", "7", "ASSET");

        JsonNode theirs = json(read(other, DASHBOARD + "?from=" + TODAY + "&tenantId=" + owner.tenantId()), 200);

        assertThat(only(theirs).path("balance").asText()).isEqualTo("7");
        assertThat(only(theirs).path("expenses").asText()).isEqualTo("0");
        assertThat(only(theirs).path("spending")).isEmpty();
        assertThat(only(theirs).path("accounts")).hasSize(1);
        assertThat(theirs.path("goals")).isEmpty();
        assertThat(theirs.path("activeGoals").asInt()).isZero();
        assertThat(json(read(other, TRANSACTIONS + "?trackedOnly=true&type=EXPENSE"), 200)
                .path("totalItems").asInt()).isZero();
    }

    @Test
    void rejectsInvalidPeriodsAndMissingSessions() throws Exception {
        for (String query : List.of("", "?from=nonsense", "?from=2026-02-30", "?from=" + TODAY.plusDays(2),
                "?from=" + TODAY + "&to=" + TODAY.minusDays(1), "?from=" + TODAY + "&to=" + TODAY.plusDays(2),
                "?from=" + TODAY.minusYears(5).minusDays(1))) {
            assertThat(read(owner, DASHBOARD + query).getStatus()).as(query).isEqualTo(400);
        }
        assertThat(read(owner, DASHBOARD + "?from=" + TODAY.minusYears(5)).getStatus()).isEqualTo(200);
        assertThat(mockMvc.perform(get(DASHBOARD + "?from=" + TODAY)).andReturn().getResponse().getStatus())
                .isEqualTo(401);
    }

    @Test
    void staysFastWithTwentyThousandTransactions() throws Exception {
        String account = createAccount(owner, "GHS", "0", "ASSET");
        record(account, "EXPENSE", "1", TODAY, null);
        addExpenses(account, 20_000);
        dashboard(owner, TODAY, null);

        long started = System.nanoTime();
        JsonNode ghs = only(dashboard(owner, TODAY.minusYears(5), null));
        long milliseconds = (System.nanoTime() - started) / 1_000_000;

        System.out.println("Dashboard over 20,001 transactions took " + milliseconds + " ms");
        assertThat(ghs.path("expenses").asText()).isEqualTo("20001");
        assertThat(ghs.path("balance").asText()).isEqualTo("-20001");
        assertThat(ghs.path("series").size()).isLessThanOrEqualTo(61);
        assertThat(milliseconds).isLessThan(3_000);
    }

    /** Adds one-unit expenses spread over 1,000 days, through the same draft-then-post rules as the app. */
    private void addExpenses(String account, int number) {
        jdbcTemplate.update(
                "INSERT INTO financial_transactions (id, tenant_id, transaction_type, status, description, "
                        + "occurred_at, actor_id, idempotency_key, request_hash) "
                        + "WITH RECURSIVE digits AS (SELECT 0 AS n UNION ALL SELECT n + 1 FROM digits WHERE n < 199) "
                        + "SELECT UUID_TO_BIN(UUID()), ?, 'EXPENSE', 'DRAFT', 'Bulk', "
                        + "DATE_SUB(CURDATE(), INTERVAL (a.n * 200 + b.n) % 1000 DAY), ?, "
                        + "CONCAT('bulk:', a.n * 200 + b.n), UNHEX(SHA2('bulk', 256)) "
                        + "FROM digits a CROSS JOIN digits b WHERE a.n * 200 + b.n < ?",
                bytes(owner.tenantId()), bytes(owner.userId()), number);
        for (String[] line : new String[][] {
                {"1", "CREDIT", "ledger.financial_account_id = UUID_TO_BIN('" + account + "')"},
                {"2", "DEBIT", "ledger.system_account_code = 'EXPENSE' AND ledger.currency = 'GHS'"}}) {
            jdbcTemplate.update(
                    "INSERT INTO ledger_entries (id, tenant_id, transaction_id, ledger_account_id, line_number, "
                            + "side, amount, currency) SELECT UUID_TO_BIN(UUID()), draft.tenant_id, draft.id, "
                            + "ledger.id, ?, ?, 1, 'GHS' FROM financial_transactions draft "
                            + "JOIN ledger_accounts ledger ON ledger.tenant_id = draft.tenant_id AND " + line[2]
                            + " WHERE draft.tenant_id = ? AND draft.status = 'DRAFT'",
                    Integer.valueOf(line[0]), line[1], bytes(owner.tenantId()));
        }
        jdbcTemplate.update("UPDATE financial_transactions SET status = 'POSTED' WHERE tenant_id = ? "
                + "AND status = 'DRAFT'", bytes(owner.tenantId()));
        jdbcTemplate.update("UPDATE financial_accounts SET current_balance = current_balance - ? WHERE id = ?",
                number, idBytes(account));
        jdbcTemplate.execute("ANALYZE TABLE financial_transactions, ledger_entries");
    }

    private JsonNode dashboard(FinwatchUserPrincipal principal, LocalDate from, LocalDate to) throws Exception {
        return json(read(principal, DASHBOARD + "?from=" + from + (to == null ? "" : "&to=" + to)), 200);
    }

    private static JsonNode only(JsonNode dashboard) {
        assertThat(dashboard.path("currencies")).hasSize(1);
        return dashboard.path("currencies").get(0);
    }

    private String record(String account, String type, String amount, LocalDate day, String category)
            throws Exception {
        String currency = jdbcTemplate.queryForObject(
                "SELECT currency FROM financial_accounts WHERE id = ?", String.class, idBytes(account));
        return json(send(owner, post(TRANSACTIONS).header("Idempotency-Key", key()),
                "{\"type\":\"" + type + "\",\"accountId\":\"" + account + "\",\"amount\":" + amount
                        + ",\"currency\":\"" + currency + "\",\"description\":\"Test\",\"occurredOn\":\"" + day + "\""
                        + (category == null ? "" : ",\"categoryId\":\"" + category + "\"") + "}"), 201)
                .path("id").asText();
    }

    private String category(String name) throws Exception {
        return json(send(owner, post("/api/v1/transaction-categories"),
                "{\"kind\":\"EXPENSE\",\"name\":\"" + name + "\"}"), 201).path("id").asText();
    }

    private String createGoal(String account, String target) throws Exception {
        return json(send(owner, post(GOALS).header("Idempotency-Key", key()),
                "{\"name\":\"Laptop\",\"targetAmount\":" + target + ",\"currency\":\"GHS\",\"targetDate\":\""
                        + TODAY.plusYears(1) + "\",\"fundingAccountId\":\"" + account + "\"}"), 201)
                .path("id").asText();
    }

    private void moveSavings(String goal, String direction, String account, String amount, LocalDate day)
            throws Exception {
        json(send(owner, post(GOALS + "/" + goal + "/" + direction).header("Idempotency-Key", key()),
                "{\"accountId\":\"" + account + "\",\"amount\":" + amount + ",\"currency\":\"GHS\",\"occurredOn\":\""
                        + day + "\"}"), 201);
    }

    /** Moves the start of an account into the past, as if it had been added then. */
    private void backdate(String account, LocalDate day) {
        jdbcTemplate.update("UPDATE financial_accounts SET created_at = ? WHERE id = ?",
                day.atStartOfDay(), idBytes(account));
    }

    private BigDecimal systemBalance(String code) {
        return jdbcTemplate.queryForObject(
                "SELECT SUM(IF(entry.side = 'CREDIT', entry.amount, -entry.amount)) FROM ledger_entries entry "
                        + "JOIN ledger_accounts ledger ON ledger.id = entry.ledger_account_id "
                        + "WHERE ledger.tenant_id = ? AND ledger.system_account_code = ?",
                BigDecimal.class, bytes(owner.tenantId()), code);
    }

    private static byte[] idBytes(String id) {
        return bytes(UUID.fromString(id));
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
