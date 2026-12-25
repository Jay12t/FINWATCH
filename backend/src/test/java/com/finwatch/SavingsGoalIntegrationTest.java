package com.finwatch;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.finwatch.identity.application.FinwatchUserPrincipal;
import com.finwatch.ledger.application.TransactionException;
import com.finwatch.savings.application.SavingsGoalService;
import com.finwatch.savings.application.SavingsGoalService.MoveMoney;
import com.finwatch.savings.application.SavingsGoalService.Submitted;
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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@AutoConfigureMockMvc
class SavingsGoalIntegrationTest {
    private static final String TRANSACTIONS = "/api/v1/transactions";
    private static final String GOALS = "/api/v1/savings-goals";
    private static final LocalDate TARGET_DATE = LocalDate.now(ZoneOffset.UTC).plusYears(1);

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
    private SavingsGoalService savingsGoalService;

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
    void createsAGoalAndShowsItsFigures() throws Exception {
        String account = createAccount(owner, "GHS", "500", "ASSET");

        JsonNode goal = json(create(owner, key(), goalBody(" Laptop ", "1200", "GHS", account)), 201);

        assertThat(goal.path("name").asText()).isEqualTo("Laptop");
        assertThat(goal.path("description").asText()).isEqualTo("For school");
        assertThat(goal.path("status").asText()).isEqualTo("ACTIVE");
        assertThat(goal.path("targetAmount").isTextual()).isTrue();
        assertThat(goal.path("targetAmount").asText()).isEqualTo("1200");
        assertThat(goal.path("savedAmount").asText()).isEqualTo("0");
        assertThat(goal.path("remainingAmount").asText()).isEqualTo("1200");
        assertThat(goal.path("percentComplete").asText()).isEqualTo("0");
        assertThat(goal.path("suggestedMonthlyContribution").asText()).isEqualTo("100");
        assertThat(goal.path("targetDate").asText()).isEqualTo(TARGET_DATE.toString());
        assertThat(goal.path("fundingAccountName").asText()).isEqualTo("Wallet");
        assertThat(goal.path("createdAt").isNull()).isFalse();
        assertThat(balance(account)).isEqualByComparingTo("500");
        assertThat(auditCount("SAVINGS_GOAL_CREATED")).isEqualTo(1);
    }

    @Test
    void contributionIsABalancedTransferThatLeavesTotalWealthUnchanged() throws Exception {
        String account = createAccount(owner, "GHS", "500", "ASSET");
        String goal = createGoal(account, "1000");

        JsonNode after = json(contribute(owner, key(), goal, moveBody(account, "120.50000001", "GHS")), 201);

        assertThat(balance(account)).isEqualByComparingTo("379.49999999");
        assertThat(after.path("savedAmount").asText()).isEqualTo("120.50000001");
        assertThat(after.path("percentComplete").asText()).isEqualTo("12.05");
        assertThat(balance(account).add(ledgerSaved(goal))).isEqualByComparingTo("500");
        JsonNode movement = movements(goal).path("items").get(0);
        assertThat(entries(movement.path("transactionId").asText()))
                .containsExactly("GOAL DEBIT 120.50000001", "ACCOUNT CREDIT 120.50000001");
        assertThat(count("SELECT COUNT(*) FROM financial_transactions WHERE tenant_id = ? "
                + "AND transaction_type IN ('INCOME', 'EXPENSE')", bytes(owner.tenantId()))).isZero();

        JsonNode history = json(read(owner, TRANSACTIONS + "?type=TRANSFER"), 200);
        assertThat(history.path("totalItems").asInt()).isEqualTo(1);
        JsonNode transfer = history.path("items").get(0);
        assertThat(transfer.path("description").asText()).isEqualTo("Saved to Laptop");
        assertThat(transfer.path("direction").asText()).isEqualTo("OUT");
        assertThat(transfer.path("reversible").asBoolean()).isFalse();
        json(send(owner, post(TRANSACTIONS + "/" + transfer.path("id").asText() + "/reversal")
                .header("Idempotency-Key", key()), null), 409);
        assertThat(auditCount("TRANSACTION_POSTED")).isEqualTo(1);
    }

    @Test
    void withdrawalReturnsMoneyToTheChosenAccount() throws Exception {
        String account = createAccount(owner, "GHS", "500", "ASSET");
        String second = createAccount(owner, "GHS", "0", "ASSET");
        String goal = createGoal(account, "1000");
        json(contribute(owner, key(), goal, moveBody(account, "300", "GHS")), 201);

        JsonNode after = json(withdraw(owner, key(), goal, moveBody(second, "100", "GHS")), 201);

        assertThat(balance(account)).isEqualByComparingTo("200");
        assertThat(balance(second)).isEqualByComparingTo("100");
        assertThat(after.path("savedAmount").asText()).isEqualTo("200");
        assertThat(after.path("contributedAmount").asText()).isEqualTo("300");
        assertThat(after.path("withdrawnAmount").asText()).isEqualTo("100");
        JsonNode movements = movements(goal);
        assertThat(movements.path("totalItems").asInt()).isEqualTo(2);
        assertThat(movements.path("items").findValuesAsText("kind")).containsExactly("WITHDRAWAL", "CONTRIBUTION");
        assertThat(entries(movements.path("items").get(0).path("transactionId").asText()))
                .containsExactly("ACCOUNT DEBIT 100.00000000", "GOAL CREDIT 100.00000000");
        assertThat(json(read(owner, GOALS + "/" + goal + "/movements?size=1&page=1"), 200)
                .path("items").findValuesAsText("kind")).containsExactly("CONTRIBUTION");
    }

    @Test
    void neitherSideCanBeOverdrawn() throws Exception {
        String account = createAccount(owner, "GHS", "50", "ASSET");
        String goal = createGoal(account, "1000");

        JsonNode problem = json(contribute(owner, key(), goal, moveBody(account, "50.01", "GHS")), 409);
        assertThat(problem.path("detail").asText()).isEqualTo("This account has only GHS 50.00.");
        json(contribute(owner, key(), goal, moveBody(account, "50", "GHS")), 201);
        problem = json(withdraw(owner, key(), goal, moveBody(account, "50.00000001", "GHS")), 409);
        assertThat(problem.path("detail").asText()).isEqualTo("This goal has only GHS 50.00.");

        assertThat(balance(account)).isEqualByComparingTo("0");
        assertThat(ledgerSaved(goal)).isEqualByComparingTo("50");
    }

    @Test
    void repeatedSubmissionsApplyOnce() throws Exception {
        String account = createAccount(owner, "GHS", "500", "ASSET");
        String createKey = key();
        JsonNode goal = json(create(owner, createKey, goalBody("Laptop", "1000", "GHS", account)), 201);
        String id = goal.path("id").asText();
        assertThat(json(create(owner, createKey, goalBody("Laptop", "1000.00", "GHS", account)), 200).path("id"))
                .isEqualTo(goal.path("id"));
        json(create(owner, createKey, goalBody("Laptop", "1001", "GHS", account)), 409);
        assertThat(json(read(owner, GOALS), 200).path("goals")).hasSize(1);

        String moveKey = key();
        json(contribute(owner, moveKey, id, moveBody(account, "10", "GHS")), 201);
        json(contribute(owner, moveKey, id, moveBody(account, "10", "GHS")), 200);
        json(contribute(owner, moveKey, id, moveBody(account, "11", "GHS")), 409);
        json(withdraw(owner, moveKey, id, moveBody(account, "10", "GHS")), 409);
        assertThat(balance(account)).isEqualByComparingTo("490");
        json(send(owner, post(GOALS + "/" + id + "/contributions"), moveBody(account, "1", "GHS")), 400);
        json(create(owner, "short", goalBody("Laptop", "1", "GHS", account)), 400);
    }

    @Test
    void simultaneousDuplicatesMoveMoneyOnce() throws Exception {
        String account = createAccount(owner, "GHS", "500", "ASSET");
        String goal = createGoal(account, "1000");
        String key = key();

        List<Object> results = runTogether(8, attempt -> savingsGoalService.move(move(goal, account, key, true, "25")));

        assertThat(results).allSatisfy(result -> assertThat(result).isInstanceOf(Submitted.class));
        assertThat(results.stream().filter(result -> !((Submitted) result).replayed())).hasSize(1);
        assertThat(balance(account)).isEqualByComparingTo("475");
        assertThat(ledgerSaved(goal)).isEqualByComparingTo("25");
    }

    @Test
    void simultaneousMovementsNeverOverdraw() throws Exception {
        String account = createAccount(owner, "GHS", "100", "ASSET");
        String goal = createGoal(account, "1000");

        List<Object> in = runTogether(8, attempt -> savingsGoalService.move(move(goal, account, key(), true, "30")));
        assertThat(in.stream().filter(Submitted.class::isInstance)).hasSize(3);
        assertThat(in.stream().filter(TransactionException.class::isInstance)).hasSize(5);
        assertThat(balance(account)).isEqualByComparingTo("10");

        List<Object> out = runTogether(8, attempt -> savingsGoalService.move(move(goal, account, key(), false, "40")));
        assertThat(out.stream().filter(Submitted.class::isInstance)).hasSize(2);
        assertThat(balance(account)).isEqualByComparingTo("90");
        assertThat(ledgerSaved(goal)).isEqualByComparingTo("10");
    }

    @Test
    void editsAGoalWithinTheRules() throws Exception {
        String account = createAccount(owner, "GHS", "500", "ASSET");
        String second = createAccount(owner, "GHS", "0", "ASSET");
        String dollars = createAccount(owner, "USD", "0", "ASSET");
        String goal = createGoal(account, "1000");
        json(contribute(owner, key(), goal, moveBody(account, "100", "GHS")), 201);

        JsonNode edited = json(send(owner, put(GOALS + "/" + goal), updateBody("Phone", "400", second, TARGET_DATE)), 200);

        assertThat(edited.path("name").asText()).isEqualTo("Phone");
        assertThat(edited.path("percentComplete").asText()).isEqualTo("25");
        assertThat(edited.path("fundingAccountId").asText()).isEqualTo(second);
        assertThat(edited.path("description").isNull()).isTrue();
        json(send(owner, put(GOALS + "/" + goal), updateBody("Phone", "400", dollars, TARGET_DATE)), 400);
        json(send(owner, put(GOALS + "/" + goal), updateBody("Phone", "0", second, TARGET_DATE)), 400);
        json(send(owner, put(GOALS + "/" + goal),
                updateBody("Phone", "400", second, LocalDate.now(ZoneOffset.UTC).minusDays(1))), 400);

        jdbcTemplate.update("UPDATE savings_goals SET target_date = '2020-01-01' WHERE id = ?", idBytes(goal));
        JsonNode overdue = json(send(owner, put(GOALS + "/" + goal),
                updateBody("Late phone", "400", second, LocalDate.of(2020, 1, 1))), 200);
        assertThat(overdue.path("daysRemaining").asInt()).isZero();
        assertThat(overdue.path("suggestedMonthlyContribution").isNull()).isTrue();
        assertThat(auditCount("SAVINGS_GOAL_UPDATED")).isEqualTo(2);
    }

    @Test
    void completesPausesAndCancelsGoals() throws Exception {
        String account = createAccount(owner, "GHS", "500", "ASSET");
        String goal = createGoal(account, "200");

        json(changeStatus(goal, "PAUSED"), 200);
        json(contribute(owner, key(), goal, moveBody(account, "200", "GHS")), 409);
        json(changeStatus(goal, "ACTIVE"), 200);
        json(changeStatus(goal, "COMPLETED"), 409);
        json(contribute(owner, key(), goal, moveBody(account, "200", "GHS")), 201);
        assertThat(json(changeStatus(goal, "CANCELLED"), 409).path("detail").asText()).contains("Withdraw the money");

        JsonNode completed = json(changeStatus(goal, "COMPLETED"), 200);
        assertThat(completed.path("completedAt").isNull()).isFalse();
        json(contribute(owner, key(), goal, moveBody(account, "1", "GHS")), 409);
        JsonNode spent = json(withdraw(owner, key(), goal, moveBody(account, "200", "GHS")), 201);
        assertThat(spent.path("status").asText()).isEqualTo("COMPLETED");
        assertThat(spent.path("percentComplete").asText()).isEqualTo("100");
        assertThat(balance(account)).isEqualByComparingTo("500");

        String abandoned = createGoal(account, "300");
        assertThat(json(changeStatus(abandoned, "CANCELLED"), 200).path("status").asText()).isEqualTo("CANCELLED");
        json(changeStatus(abandoned, "ACTIVE"), 409);
        json(contribute(owner, key(), abandoned, moveBody(account, "1", "GHS")), 409);
        json(send(owner, put(GOALS + "/" + abandoned), updateBody("Again", "1", account, TARGET_DATE)), 409);
        json(changeStatus(abandoned, "DELETED"), 400);
        assertThat(auditCount("SAVINGS_GOAL_COMPLETED")).isEqualTo(1);
        assertThat(auditCount("SAVINGS_GOAL_CANCELLED")).isEqualTo(1);
    }

    @Test
    void anotherTenantCannotSeeOrChangeAnything() throws Exception {
        String account = createAccount(owner, "GHS", "500", "ASSET");
        String goal = createGoal(account, "1000");
        json(contribute(owner, key(), goal, moveBody(account, "100", "GHS")), 201);
        String theirs = createAccount(other, "GHS", "500", "ASSET");

        json(read(other, GOALS + "/" + goal), 404);
        json(read(other, GOALS + "/" + goal + "/movements"), 404);
        json(send(other, put(GOALS + "/" + goal), updateBody("Mine", "1", theirs, TARGET_DATE)), 404);
        json(send(other, patch(GOALS + "/" + goal + "/status"), "{\"status\":\"PAUSED\"}"), 404);
        json(contribute(other, key(), goal, moveBody(theirs, "1", "GHS")), 404);
        json(withdraw(other, key(), goal, moveBody(theirs, "1", "GHS")), 404);
        json(contribute(owner, key(), goal, moveBody(theirs, "1", "GHS")), 404);
        json(withdraw(owner, key(), goal, moveBody(theirs, "1", "GHS")), 404);
        json(create(other, key(), goalBody("Theirs", "10", "GHS", account)), 404);
        json(send(owner, put(GOALS + "/" + goal), updateBody("Mine", "1", theirs, TARGET_DATE)), 404);
        JsonNode overview = json(read(other, GOALS), 200);
        assertThat(overview.path("goals")).isEmpty();
        assertThat(overview.path("totals")).isEmpty();

        assertThat(balance(account)).isEqualByComparingTo("400");
        assertThat(balance(theirs)).isEqualByComparingTo("500");
        assertThat(ledgerSaved(goal)).isEqualByComparingTo("100");
    }

    @Test
    void invalidRequestsChangeNothing() throws Exception {
        String account = createAccount(owner, "GHS", "500", "ASSET");
        String dollars = createAccount(owner, "USD", "500", "ASSET");
        String debt = createAccount(owner, "GHS", "500", "LIABILITY");
        String goal = createGoal(account, "1000");
        String today = LocalDate.now(ZoneOffset.UTC).toString();
        String valid = goalBody("Laptop", "10", "GHS", account);

        for (String amount : List.of("0", "-1", "1.000000001", "12345678901234567", "\"abc\"", "null")) {
            json(create(owner, key(), goalBody("Laptop", amount, "GHS", account)), 400);
            json(contribute(owner, key(), goal, moveBody(account, amount, "GHS")), 400);
            json(withdraw(owner, key(), goal, moveBody(account, amount, "GHS")), 400);
        }
        json(create(owner, key(), goalBody(" ", "10", "GHS", account)), 400);
        json(create(owner, key(), goalBody("x".repeat(101), "10", "GHS", account)), 400);
        json(create(owner, key(), valid.replace(TARGET_DATE.toString(), today)), 400);
        json(create(owner, key(), valid.replace(TARGET_DATE.toString(), "2027-02-30")), 400);
        json(create(owner, key(), goalBody("Laptop", "10", "USD", account)), 400);
        json(create(owner, key(), goalBody("Laptop", "10", "GHS", debt)), 400);
        json(create(owner, key(), goalBody("Laptop", "10", "GHS", UUID.randomUUID().toString())), 404);
        json(contribute(owner, key(), goal, moveBody(dollars, "10", "GHS")), 400);
        json(contribute(owner, key(), goal, moveBody(dollars, "10", "USD")), 400);
        json(contribute(owner, key(), goal, moveBody(debt, "10", "GHS")), 400);
        json(contribute(owner, key(), goal, moveBody(account, "10", "GHS").replace(today, TARGET_DATE.toString())), 400);
        json(send(owner, patch("/api/v1/accounts/" + account + "/status"), "{\"status\":\"INACTIVE\"}"), 200);
        json(create(owner, key(), valid), 409);
        json(contribute(owner, key(), goal, moveBody(account, "10", "GHS")), 409);

        assertThat(balance(account)).isEqualByComparingTo("500");
        assertThat(movements(goal).path("totalItems").asInt()).isZero();
        assertThat(json(read(owner, GOALS), 200).path("goals")).hasSize(1);
    }

    @Test
    void totalsAreKeptApartByCurrency() throws Exception {
        String cedis = createAccount(owner, "GHS", "500", "ASSET");
        String dollars = createAccount(owner, "USD", "500", "ASSET");
        String first = createGoal(cedis, "100");
        createGoal(cedis, "50");
        json(contribute(owner, key(), first, moveBody(cedis, "30", "GHS")), 201);
        String second = json(create(owner, key(), goalBody("Trip", "80", "USD", dollars)), 201).path("id").asText();
        json(contribute(owner, key(), second, moveBody(dollars, "80", "USD")), 201);

        JsonNode totals = json(read(owner, GOALS), 200).path("totals");

        assertThat(totals.findValuesAsText("currency")).containsExactly("GHS", "USD");
        assertThat(totals.findValuesAsText("savedAmount")).containsExactly("30", "80");
        assertThat(totals.findValuesAsText("remainingAmount")).containsExactly("120", "0");
    }

    @Test
    void databaseKeepsEachGoalLedgerTiedToItsGoal() throws Exception {
        String account = createAccount(owner, "GHS", "500", "ASSET");
        String goal = createGoal(account, "100");
        assertThat(count("SELECT COUNT(*) FROM ledger_accounts WHERE savings_goal_id = ? AND account_class = 'ASSET' "
                + "AND normal_side = 'DEBIT' AND currency = 'GHS'", idBytes(goal))).isEqualTo(1);

        assertThatThrownBy(() -> jdbcTemplate.update(
                "UPDATE ledger_accounts SET savings_goal_id = NULL, system_account_code = 'CLEARING', "
                        + "account_class = NULL WHERE savings_goal_id = ?", idBytes(goal)))
                .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> jdbcTemplate.update(
                "UPDATE ledger_accounts SET currency = 'USD' WHERE savings_goal_id = ?", idBytes(goal)))
                .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> jdbcTemplate.update(
                "UPDATE savings_goals SET target_amount = 0 WHERE id = ?", idBytes(goal)))
                .isInstanceOf(DataAccessException.class);
    }

    @Test
    void sessionsAndCsrfTokensAreRequired() throws Exception {
        String goal = GOALS + "/" + UUID.randomUUID();
        for (String path : List.of(GOALS, goal, goal + "/movements")) {
            assertThat(mockMvc.perform(get(path)).andReturn().getResponse().getStatus()).isEqualTo(401);
        }
        for (MockHttpServletRequestBuilder request : List.of(post(GOALS), put(goal), patch(goal + "/status"),
                post(goal + "/contributions"), post(goal + "/withdrawals"))) {
            assertThat(mockMvc.perform(request.with(user(owner)).contentType(APPLICATION_JSON).content("{}"))
                    .andReturn().getResponse().getStatus()).isEqualTo(403);
        }
    }

    private String createGoal(String account, String target) throws Exception {
        return json(create(owner, key(), goalBody("Laptop", target, "GHS", account)), 201).path("id").asText();
    }

    private MockHttpServletResponse create(FinwatchUserPrincipal principal, String key, String body)
            throws Exception {
        return send(principal, post(GOALS).header("Idempotency-Key", key), body);
    }

    private MockHttpServletResponse contribute(FinwatchUserPrincipal principal, String key, String goal, String body)
            throws Exception {
        return send(principal, post(GOALS + "/" + goal + "/contributions").header("Idempotency-Key", key), body);
    }

    private MockHttpServletResponse withdraw(FinwatchUserPrincipal principal, String key, String goal, String body)
            throws Exception {
        return send(principal, post(GOALS + "/" + goal + "/withdrawals").header("Idempotency-Key", key), body);
    }

    private MockHttpServletResponse changeStatus(String goal, String status) throws Exception {
        return send(owner, patch(GOALS + "/" + goal + "/status"), "{\"status\":\"" + status + "\"}");
    }

    private JsonNode movements(String goal) throws Exception {
        return json(read(owner, GOALS + "/" + goal + "/movements"), 200);
    }

    private static String goalBody(String name, String target, String currency, String account) {
        return "{\"name\":\"" + name + "\",\"description\":\"For school\",\"targetAmount\":" + target
                + ",\"currency\":\"" + currency + "\",\"targetDate\":\"" + TARGET_DATE
                + "\",\"fundingAccountId\":\"" + account + "\"}";
    }

    private static String updateBody(String name, String target, String account, LocalDate targetDate) {
        return "{\"name\":\"" + name + "\",\"targetAmount\":" + target + ",\"targetDate\":\"" + targetDate
                + "\",\"fundingAccountId\":\"" + account + "\"}";
    }

    private static String moveBody(String account, String amount, String currency) {
        return "{\"accountId\":\"" + account + "\",\"amount\":" + amount + ",\"currency\":\"" + currency
                + "\",\"occurredOn\":\"" + LocalDate.now(ZoneOffset.UTC) + "\"}";
    }

    private MoveMoney move(String goal, String account, String key, boolean toGoal, String amount) {
        return new MoveMoney(owner.tenantId(), owner.userId(), key, UUID.fromString(goal), toGoal,
                UUID.fromString(account), new BigDecimal(amount), "GHS", LocalDate.now(ZoneOffset.UTC));
    }

    private BigDecimal ledgerSaved(String goal) {
        return jdbcTemplate.queryForObject(
                "SELECT SUM(IF(entry.side = 'DEBIT', entry.amount, -entry.amount)) FROM ledger_entries entry "
                        + "JOIN ledger_accounts ledger ON ledger.id = entry.ledger_account_id "
                        + "WHERE ledger.savings_goal_id = ?", BigDecimal.class, idBytes(goal));
    }

    private List<String> entries(String transactionId) {
        return jdbcTemplate.query(
                "SELECT IF(ledger.savings_goal_id IS NULL, 'ACCOUNT', 'GOAL') AS account, entry.side, entry.amount "
                        + "FROM ledger_entries entry JOIN ledger_accounts ledger ON ledger.id = entry.ledger_account_id "
                        + "WHERE entry.transaction_id = ? ORDER BY entry.line_number",
                (resultSet, rowNum) -> resultSet.getString("account") + " " + resultSet.getString("side") + " "
                        + resultSet.getBigDecimal("amount").toPlainString(),
                idBytes(transactionId));
    }

    private long auditCount(String action) {
        return count("SELECT COUNT(*) FROM ledger_audit_events WHERE tenant_id = ? AND actor_id = ? AND action = ?",
                bytes(owner.tenantId()), bytes(owner.userId()), action);
    }

    private static byte[] idBytes(String id) {
        return bytes(UUID.fromString(id));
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
