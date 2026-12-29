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
class ReportIntegrationTest {
    private static final String TRANSACTIONS = "/api/v1/transactions";
    private static final String GOALS = "/api/v1/savings-goals";
    private static final String REPORTS = "/api/v1/reports";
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
    void anEmptyWorkspaceHasNoFigures() throws Exception {
        JsonNode report = report(owner, "period=MONTH");

        assertThat(report.path("currencies")).isEmpty();
        assertThat(report.path("from").asText()).isEqualTo(TODAY.withDayOfMonth(1).toString());
        assertThat(report.path("end").asText()).isEqualTo(TODAY.toString());
    }

    @Test
    void anAccountWithoutTransactionsHasZeroFlowsAndNoPercentages() throws Exception {
        createAccount(owner, "GHS", "250.5", "ASSET");

        JsonNode ghs = only(report(owner, "period=DAY"));

        assertThat(ghs.path("income").path("total").path("amount").asText()).isEqualTo("0");
        assertThat(ghs.path("expenses").path("categories")).isEmpty();
        assertThat(ghs.path("keptPercent").isNull()).isTrue();
        assertThat(ghs.path("compared").asBoolean()).isFalse();
        assertThat(ghs.path("income").path("total").path("before").isNull()).isTrue();
        assertThat(ghs.path("balances").path("opening").asText()).isEqualTo("0");
        assertThat(ghs.path("balances").path("closing").asText()).isEqualTo("250.5");
        assertThat(movement(ghs, 0, "startingBalance")).isEqualTo("250.5");
    }

    @Test
    void incomeAndExpensesAreExactByCategoryAndByAccount() throws Exception {
        String bank = createAccount(owner, "GHS", "1000", "ASSET");
        String wallet = createAccount(owner, "GHS", "50", "ASSET");
        String salary = category("INCOME", "Salary");
        String food = category("EXPENSE", "Food");
        record(bank, "INCOME", "500.00000001", "2026-03-31", salary);
        record(wallet, "INCOME", "100", "2026-03-01", null);
        record(bank, "EXPENSE", "60", "2026-03-10", food);
        record(wallet, "EXPENSE", "15.5", "2026-03-11", food);
        record(wallet, "EXPENSE", "24.5", "2026-03-12", null);
        // The days on both sides of the month are not part of it.
        record(bank, "EXPENSE", "7", "2026-02-28", food);
        record(bank, "EXPENSE", "9", "2026-04-01", food);

        JsonNode ghs = only(report(owner, "period=MONTH&date=2026-03-15"));

        assertThat(ghs.path("income").path("total").path("amount").asText()).isEqualTo("600.00000001");
        assertThat(ghs.path("expenses").path("total").path("amount").asText()).isEqualTo("100");
        assertThat(ghs.path("netCashFlow").path("amount").asText()).isEqualTo("500.00000001");
        assertThat(ghs.path("keptPercent").asText()).isEqualTo("83.3");
        JsonNode income = ghs.path("income").path("categories");
        assertThat(names(income)).containsExactly("Salary", "null");
        assertThat(income.get(0).path("amount").path("amount").asText()).isEqualTo("500.00000001");
        JsonNode expenses = ghs.path("expenses");
        assertThat(names(expenses.path("categories"))).containsExactly("Food", "null");
        assertThat(expenses.path("categories").findValuesAsText("percent")).containsExactly("75.5", "24.5");
        assertThat(expenses.path("accounts").findValuesAsText("id")).containsExactly(bank, wallet);
        assertThat(expenses.path("accounts").findValuesAsText("percent")).containsExactly("60", "40");

        JsonNode food0 = expenses.path("categories").get(0).path("amount");
        assertThat(food0.path("before").asText()).isEqualTo("7");
        assertThat(food0.path("change").asText()).isEqualTo("68.5");
        assertThat(expenses.path("total").path("changePercent").asText()).isEqualTo("1328.6");
    }

    @Test
    void theOverviewAndTheReportAgree() throws Exception {
        String account = createAccount(owner, "GHS", "100", "ASSET");
        String gone = createAccount(owner, "GHS", "20", "ASSET");
        record(account, "INCOME", "90", TODAY, null);
        record(account, "EXPENSE", "11", TODAY, category("EXPENSE", "Food"));
        record(gone, "EXPENSE", "5", TODAY, null);
        moveSavings(createGoal(account, "100"), "contributions", account, "30", TODAY);
        assertThat(send(owner, delete(ACCOUNTS + "/" + gone), null).getStatus()).isEqualTo(204);

        JsonNode dashboard = only(json(read(owner, "/api/v1/dashboard?from=" + TODAY), 200));
        JsonNode report = only(report(owner, "period=DAY"));

        assertThat(report.path("income").path("total").path("amount")).isEqualTo(dashboard.path("income"));
        assertThat(report.path("expenses").path("total").path("amount")).isEqualTo(dashboard.path("expenses"));
        assertThat(report.path("netCashFlow").path("amount")).isEqualTo(dashboard.path("netCashFlow"));
        assertThat(report.path("balances").path("closing")).isEqualTo(dashboard.path("balance"));
        assertThat(report.path("savings").path("closing")).isEqualTo(dashboard.path("saved"));
        assertThat(report.path("expenses").path("total").path("amount").asText()).isEqualTo("16");
    }

    @Test
    void transfersMoveMoneyWithoutBeingIncomeOrExpenses() throws Exception {
        String bank = createAccount(owner, "GHS", "500", "ASSET");
        String wallet = createAccount(owner, "GHS", "0", "ASSET");
        json(send(owner, post("/api/v1/transfers").header("Idempotency-Key", key()),
                "{\"sourceAccountId\":\"" + bank + "\",\"destinationAccountId\":\"" + wallet
                        + "\",\"amount\":120,\"currency\":\"GHS\",\"occurredOn\":\"" + TODAY + "\"}"), 201);

        JsonNode ghs = only(report(owner, "period=DAY"));

        assertThat(ghs.path("income").path("total").path("amount").asText()).isEqualTo("0");
        assertThat(ghs.path("expenses").path("total").path("amount").asText()).isEqualTo("0");
        assertThat(ghs.path("balances").path("closing").asText()).isEqualTo("500");
        assertThat(movement(ghs, 0, "transfersOut")).isEqualTo("-120");
        assertThat(movement(ghs, 1, "transfersIn")).isEqualTo("120");
        assertThat(movement(ghs, 0, "toSavings")).isEqualTo("0");
        requireBalancesAddUp(ghs);
    }

    @Test
    void savingsMovesAreShownAsSavingsOnly() throws Exception {
        String account = createAccount(owner, "GHS", "500", "ASSET");
        String goal = createGoal(account, "200");
        moveSavings(goal, "contributions", account, "50", LocalDate.of(2026, 2, 10));
        moveSavings(goal, "contributions", account, "120", LocalDate.of(2026, 3, 5));
        moveSavings(goal, "withdrawals", account, "20", LocalDate.of(2026, 3, 20));

        JsonNode ghs = only(report(owner, "period=MONTH&date=2026-03-01"));

        assertThat(ghs.path("income").path("total").path("amount").asText()).isEqualTo("0");
        assertThat(ghs.path("expenses").path("total").path("amount").asText()).isEqualTo("0");
        JsonNode savings = ghs.path("savings");
        assertThat(savings.path("opening").asText()).isEqualTo("50");
        assertThat(savings.path("contributed").path("amount").asText()).isEqualTo("120");
        assertThat(savings.path("contributed").path("before").asText()).isEqualTo("50");
        assertThat(savings.path("withdrawn").path("amount").asText()).isEqualTo("20");
        assertThat(savings.path("closing").asText()).isEqualTo("150");
        assertThat(savings.path("goals").get(0).path("opening").asText()).isEqualTo("50");
        assertThat(savings.path("goals").get(0).path("percentComplete").asText()).isEqualTo("75");
        assertThat(movement(ghs, 0, "toSavings")).isEqualTo("-120");
        assertThat(movement(ghs, 0, "fromSavings")).isEqualTo("20");
        JsonNode series = ghs.path("series");
        assertThat(series.get(3).path("saved").asText()).isEqualTo("50");
        assertThat(series.get(4).path("saved").asText()).isEqualTo("170");
        assertThat(series.get(series.size() - 1).path("saved").asText()).isEqualTo("150");
    }

    @Test
    void aLateReversalLeavesTheFlowsAndExplainsTheBalance() throws Exception {
        String account = createAccount(owner, "GHS", "100", "ASSET");
        LocalDate past = LocalDate.of(2026, 3, 10);
        String expense = record(account, "EXPENSE", "40", past, null);
        record(account, "EXPENSE", "5", past, null);
        json(send(owner, post(TRANSACTIONS + "/" + expense + "/reversal").header("Idempotency-Key", key()), null), 201);

        JsonNode march = only(report(owner, "period=MONTH&date=" + past));
        assertThat(march.path("expenses").path("total").path("amount").asText()).isEqualTo("5");
        assertThat(march.path("balances").path("closing").asText()).isEqualTo("-45");
        assertThat(movement(march, 0, "reversed")).isEqualTo("-40");
        requireBalancesAddUp(march);

        JsonNode today = only(report(owner, "period=DAY"));
        assertThat(today.path("income").path("total").path("amount").asText()).isEqualTo("0");
        assertThat(today.path("expenses").path("total").path("amount").asText()).isEqualTo("0");
        assertThat(movement(today, 0, "reversed")).isEqualTo("40");
        assertThat(today.path("balances").path("closing").asText()).isEqualTo("95");
        requireBalancesAddUp(today);
    }

    @Test
    void currenciesAreNeverCombined() throws Exception {
        String cedis = createAccount(owner, "GHS", "100", "ASSET");
        createAccount(owner, "GHS", "300", "ASSET");
        String dollars = createAccount(owner, "USD", "70", "ASSET");
        record(cedis, "EXPENSE", "10", TODAY, null);
        record(dollars, "EXPENSE", "20", TODAY, null);

        JsonNode currencies = report(owner, "period=DAY").path("currencies");

        assertThat(currencies.findValuesAsText("currency")).containsExactly("GHS", "USD");
        assertThat(currencies.get(0).path("expenses").path("total").path("amount").asText()).isEqualTo("10");
        assertThat(currencies.get(0).path("balances").path("closing").asText()).isEqualTo("390");
        assertThat(currencies.get(1).path("expenses").path("total").path("amount").asText()).isEqualTo("20");
        assertThat(currencies.get(1).path("balances").path("closing").asText()).isEqualTo("50");
    }

    @Test
    void removedAccountsKeepTheirHistoryAndExcludedOnesStayOut() throws Exception {
        String kept = createAccount(owner, "GHS", "100", "ASSET");
        String removed = createAccount(owner, "GHS", "50", "ASSET");
        String excluded = createAccount(owner, "GHS", "900", "ASSET");
        for (String account : List.of(kept, removed, excluded)) {
            record(account, "EXPENSE", "10", TODAY, null);
        }
        json(send(owner, patch(ACCOUNTS + "/" + excluded + "/tracking"), "{\"includeInTracking\":false}"), 200);
        assertThat(send(owner, delete(ACCOUNTS + "/" + removed), null).getStatus()).isEqualTo(204);
        assertThat(send(owner, delete(ACCOUNTS + "/" + excluded), null).getStatus()).isEqualTo(204);

        JsonNode ghs = only(report(owner, "period=DAY"));

        assertThat(ghs.path("expenses").path("total").path("amount").asText()).isEqualTo("20");
        assertThat(ghs.path("expenses").path("accounts").findValuesAsText("removed"))
                .containsExactlyInAnyOrder("false", "true");
        assertThat(ghs.path("balances").path("closing").asText()).isEqualTo("90");
        JsonNode accounts = ghs.path("balances").path("accounts");
        assertThat(accounts.findValuesAsText("id")).containsExactly(kept, removed);
        assertThat(accounts.get(0).path("percent").asText()).isEqualTo("100");
        assertThat(accounts.get(1).path("removed").asBoolean()).isTrue();
        assertThat(accounts.get(1).path("percent").isNull()).isTrue();
        requireBalancesAddUp(ghs);
    }

    @Test
    void moneyOwedLowersTheTotal() throws Exception {
        createAccount(owner, "GHS", "300", "ASSET");
        String loan = createAccount(owner, "GHS", "120", "LIABILITY");
        record(loan, "EXPENSE", "30", TODAY, null);

        JsonNode ghs = only(report(owner, "period=DAY"));

        assertThat(ghs.path("balances").path("closing").asText()).isEqualTo("150");
        assertThat(ghs.path("expenses").path("total").path("amount").asText()).isEqualTo("30");
        assertThat(movement(ghs, 1, "expenses")).isEqualTo("-30");
        assertThat(ghs.path("balances").path("accounts").get(1).path("percent").isNull()).isTrue();
        requireBalancesAddUp(ghs);
    }

    @Test
    void everyPeriodAndStepAddsUpToTheSameRecords() throws Exception {
        String account = createAccount(owner, "GHS", "0", "ASSET");
        for (String day : List.of("2025-01-01", "2025-02-28", "2025-03-31", "2025-04-01", "2025-08-15", "2025-12-31")) {
            record(account, "INCOME", "10", day, null);
        }
        record(account, "INCOME", "1000", "2024-12-31", null);
        record(account, "INCOME", "1000", "2026-01-01", null);

        assertThat(incomes("period=YEAR&date=2025-07-01")).containsExactly(
                "10", "10", "10", "10", "0", "0", "0", "10", "0", "0", "0", "10");
        assertThat(incomes("period=YEAR&date=2025-07-01&step=QUARTER")).containsExactly("30", "10", "10", "10");
        assertThat(incomes("period=YEAR&date=2025-07-01&step=YEAR")).containsExactly("60");
        assertThat(incomes("period=YEAR&date=2025-07-01&step=DAY")).hasSize(365);
        assertThat(incomes("period=QUARTER&date=2025-02-02&step=MONTH")).containsExactly("10", "10", "10");
        assertThat(incomes("period=CUSTOM&from=2025-03-31&to=2025-04-01")).containsExactly("10", "10");
        JsonNode year = report(owner, "period=YEAR&date=2025-07-01&compare=YEAR_BEFORE");
        assertThat(year.path("comparedWith").path("from").asText()).isEqualTo("2024-01-01");
        assertThat(only(year).path("income").path("total").path("before").asText()).isEqualTo("1000");
        JsonNode alone = report(owner, "period=YEAR&date=2025-07-01&compare=NONE");
        assertThat(alone.path("comparedWith").isNull()).isTrue();
        assertThat(only(alone).path("income").path("total").path("change").isNull()).isTrue();
    }

    @Test
    void anotherPersonSeesNoneOfIt() throws Exception {
        String account = createAccount(owner, "GHS", "500", "ASSET");
        record(account, "EXPENSE", "50", TODAY, category("EXPENSE", "Food"));
        moveSavings(createGoal(account, "10"), "contributions", account, "5", TODAY);
        createAccount(other, "GHS", "7", "ASSET");

        JsonNode theirs = only(report(other, "period=YEAR&tenantId=" + owner.tenantId()));

        assertThat(theirs.path("expenses").path("total").path("amount").asText()).isEqualTo("0");
        assertThat(theirs.path("expenses").path("categories")).isEmpty();
        assertThat(theirs.path("balances").path("closing").asText()).isEqualTo("7");
        assertThat(theirs.path("balances").path("accounts")).hasSize(1);
        assertThat(theirs.path("savings").path("goals")).isEmpty();
        assertThat(theirs.path("savings").path("closing").asText()).isEqualTo("0");
    }

    @Test
    void refusesUnusableRequestsAndMissingSessions() throws Exception {
        for (String query : List.of("", "period=DECADE", "period=MONTH&date=2026-02-30",
                "period=MONTH&date=" + TODAY.plusDays(2), "period=MONTH&date=1969-12-31",
                "period=CUSTOM", "period=CUSTOM&from=" + TODAY,
                "period=CUSTOM&from=" + TODAY + "&to=" + TODAY.minusDays(1),
                "period=CUSTOM&from=" + TODAY + "&to=" + TODAY.plusDays(2),
                "period=CUSTOM&from=" + TODAY.minusYears(5).minusDays(1) + "&to=" + TODAY,
                "period=CUSTOM&from=" + TODAY.minusYears(5) + "&to=" + TODAY + "&step=DAY",
                "period=MONTH&compare=NEXT")) {
            assertThat(read(owner, REPORTS + "?" + query).getStatus()).as(query).isEqualTo(400);
        }
        assertThat(mockMvc.perform(get(REPORTS + "?period=MONTH")).andReturn().getResponse().getStatus())
                .isEqualTo(401);
        // The address only answers questions.
        assertThat(send(owner, post(REPORTS + "?period=MONTH"), "{}").getStatus()).isEqualTo(405);
    }

    @Test
    void staysFastWithTwentyThousandTransactions() throws Exception {
        String account = createAccount(owner, "GHS", "0", "ASSET");
        record(account, "EXPENSE", "1", TODAY, null);
        addExpenses(account, 20_000);
        String range = "period=CUSTOM&from=" + TODAY.minusYears(5) + "&to=" + TODAY;
        report(owner, "period=DAY");

        long started = System.nanoTime();
        JsonNode ghs = only(report(owner, range));
        long milliseconds = (System.nanoTime() - started) / 1_000_000;

        System.out.println("Report over 20,001 transactions took " + milliseconds + " ms");
        assertThat(ghs.path("expenses").path("total").path("amount").asText()).isEqualTo("20001");
        requireBalancesAddUp(ghs);
        assertThat(milliseconds).isLessThan(4_000);
    }

    /** Opening balance plus every movement must equal the closing balance, on every account. */
    private static void requireBalancesAddUp(JsonNode currency) {
        for (JsonNode account : currency.path("balances").path("accounts")) {
            BigDecimal total = new BigDecimal(account.path("opening").asText());
            for (JsonNode amount : account.path("movements")) {
                total = total.add(new BigDecimal(amount.asText()));
            }
            assertThat(total).as(account.toString())
                    .isEqualByComparingTo(new BigDecimal(account.path("closing").asText()));
        }
    }

    private static String movement(JsonNode currency, int account, String kind) {
        return currency.path("balances").path("accounts").get(account).path("movements").path(kind).asText();
    }

    private static List<String> names(JsonNode lines) {
        List<String> names = new ArrayList<>();
        lines.forEach(line -> names.add(line.path("name").asText()));
        return names;
    }

    private List<String> incomes(String query) throws Exception {
        return only(report(owner, query)).path("series").findValuesAsText("income");
    }

    private JsonNode report(FinwatchUserPrincipal principal, String query) throws Exception {
        return json(read(principal, REPORTS + "?" + query), 200);
    }

    private static JsonNode only(JsonNode report) {
        assertThat(report.path("currencies")).hasSize(1);
        return report.path("currencies").get(0);
    }

    private String record(String account, String type, String amount, String day, String category) throws Exception {
        return record(account, type, amount, LocalDate.parse(day), category);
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

    private String category(String kind, String name) throws Exception {
        return json(send(owner, post("/api/v1/transaction-categories"),
                "{\"kind\":\"" + kind + "\",\"name\":\"" + name + "\"}"), 201).path("id").asText();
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

    private long count(String sql, Object... parameters) {
        Long value = jdbcTemplate.queryForObject(sql, Long.class, parameters);
        return value == null ? 0 : value;
    }

    private static String key() {
        return UUID.randomUUID().toString();
    }
}
