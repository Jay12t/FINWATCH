package com.finwatch;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.finwatch.identity.application.FinwatchUserPrincipal;
import com.finwatch.ledger.application.TransactionException;
import com.finwatch.ledger.application.TransactionService;
import com.finwatch.ledger.application.TransactionService.RecordedTransfer;
import com.finwatch.ledger.application.TransferCommand;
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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.IntFunction;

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
class TransferIntegrationTest {
    private static final String TRANSFERS = "/api/v1/transfers";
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
    void everyBalanceMatchesItsLedgerAndEveryJournalBalances() {
        assertThat(count("SELECT COUNT(*) FROM v_ledger_balance_reconciliation WHERE difference <> 0")).isZero();
        assertThat(count("SELECT COUNT(*) FROM financial_transactions WHERE status <> 'POSTED'")).isZero();
        assertThat(count("SELECT COUNT(*) FROM (SELECT transaction_id FROM ledger_entries GROUP BY transaction_id "
                + "HAVING SUM(IF(side = 'DEBIT', amount, -amount)) <> 0) unbalanced")).isZero();
    }

    @Test
    void movesMoneyWithOneDebitAndOneCreditAndKeepsTheTotal() throws Exception {
        String bank = createAccount(owner, "Bank", "GHS", "500.10", "ASSET");
        String wallet = createAccount(owner, "Wallet", "GHS", "20", "ASSET");

        JsonNode transfer = json(transfer(owner, key(), body(bank, wallet, "120.00000001", "GHS",
                ",\"description\":\" Weekly cash \",\"reference\":\" MM-42 \"")), 201);

        assertThat(balance(bank)).isEqualByComparingTo("380.09999999");
        assertThat(balance(wallet)).isEqualByComparingTo("140.00000001");
        assertThat(balance(bank).add(balance(wallet))).isEqualByComparingTo("520.10");
        assertThat(entries(transfer)).containsExactly("Wallet DEBIT 120.00000001", "Bank CREDIT 120.00000001");
        assertThat(transfer.path("amount").isTextual()).isTrue();
        assertThat(transfer.path("amount").asText()).isEqualTo("120.00000001");
        assertThat(transfer.path("sourceAccountName").asText()).isEqualTo("Bank");
        assertThat(transfer.path("destinationAccountName").asText()).isEqualTo("Wallet");
        assertThat(transfer.path("description").asText()).isEqualTo("Weekly cash");
        assertThat(transfer.path("reference").asText()).isEqualTo("MM-42");
        assertThat(transfer.path("occurredOn").asText()).isEqualTo("2026-03-14");
        assertThat(count("SELECT COUNT(*) FROM ledger_audit_events WHERE transaction_id = ? AND actor_id = ? "
                        + "AND event_data ->> '$.financialAccountId' = ? AND event_data ->> '$.destinationAccountId' = ?",
                idBytes(transfer), bytes(owner.userId()), bank, wallet)).isEqualTo(1);
    }

    @Test
    void theWholeBalanceCanMoveAndOptionalTextGetsADefault() throws Exception {
        String bank = createAccount(owner, "Bank", "GHS", "75.5", "ASSET");
        String wallet = createAccount(owner, "Wallet", "GHS", "0", "ASSET");

        JsonNode transfer = json(transfer(owner, key(), body(bank, wallet, "75.5", "GHS",
                ",\"description\":\" \",\"reference\":\"\"")), 201);

        assertThat(balance(bank)).isEqualByComparingTo("0");
        assertThat(transfer.path("description").asText()).isEqualTo("Transfer from Bank to Wallet");
        assertThat(transfer.path("reference").isNull()).isTrue();
    }

    @Test
    void repeatingASubmissionMovesTheMoneyOnce() throws Exception {
        String bank = createAccount(owner, "Bank", "GHS", "100", "ASSET");
        String wallet = createAccount(owner, "Wallet", "GHS", "0", "ASSET");
        String key = key();
        JsonNode first = json(transfer(owner, key, body(bank, wallet, "60", "GHS", "")), 201);

        // Only 40 is left, so this passes only if it is recognised as the same submission.
        assertThat(json(transfer(owner, key, body(bank, wallet, "60.00", "GHS", "")), 200)).isEqualTo(first);
        for (String different : List.of(
                body(bank, wallet, "10", "GHS", ""),
                body(wallet, bank, "60", "GHS", ""),
                body(bank, wallet, "60", "GHS", ",\"reference\":\"changed\""))) {
            assertThat(json(transfer(owner, key, different), 409).path("detail").asText()).contains("already used");
        }

        assertThat(balance(bank)).isEqualByComparingTo("40");
        assertThat(balance(wallet)).isEqualByComparingTo("60");
    }

    @Test
    void refusedTransfersMoveNothing() throws Exception {
        String bank = createAccount(owner, "Bank", "GHS", "100", "ASSET");
        String wallet = createAccount(owner, "Wallet", "GHS", "5", "ASSET");
        String dollars = createAccount(owner, "Dollars", "USD", "50", "ASSET");
        String loan = createAccount(owner, "Loan", "GHS", "300", "LIABILITY");
        String inactive = createAccount(owner, "Inactive", "GHS", "10", "ASSET");
        String removed = createAccount(owner, "Removed", "GHS", "10", "ASSET");
        json(send(owner, patch("/api/v1/accounts/" + inactive + "/status"), "{\"status\":\"INACTIVE\"}"), 200);
        json(send(owner, delete("/api/v1/accounts/" + removed), null), 204);

        assertThat(json(transfer(owner, key(), body(bank, wallet, "100.00000001", "GHS", "")), 409)
                .path("detail").asText()).isEqualTo("This account has only GHS 100.00.");
        for (String amount : List.of("0", "-1", "1.000000001", "12345678901234567", "\"abc\"", "null")) {
            json(transfer(owner, key(), body(bank, wallet, amount, "GHS", "")), 400);
        }
        json(transfer(owner, key(), body(bank, bank, "1", "GHS", "")), 400);
        json(transfer(owner, key(), body(bank, dollars, "1", "GHS", "")), 400);
        json(transfer(owner, key(), body(dollars, bank, "1", "GHS", "")), 400);
        json(transfer(owner, key(), body(bank, wallet, "1", "USD", "")), 400);
        json(transfer(owner, key(), body(loan, bank, "1", "GHS", "")), 400);
        json(transfer(owner, key(), body(bank, loan, "1", "GHS", "")), 400);
        for (String unusable : List.of(inactive, removed)) {
            json(transfer(owner, key(), body(unusable, bank, "1", "GHS", "")), 409);
            json(transfer(owner, key(), body(bank, unusable, "1", "GHS", "")), 409);
        }
        json(transfer(owner, key(), body(bank, UUID.randomUUID().toString(), "1", "GHS", "")), 404);
        json(transfer(owner, key(), body(bank, wallet, "1", "GHS", "")
                .replace("2026-03-14", LocalDate.now(ZoneOffset.UTC).plusDays(3).toString())), 400);
        json(transfer(owner, key(), body(bank, wallet, "1", "GHS", ",\"reference\":\"" + "x".repeat(161) + "\"")), 400);
        json(transfer(owner, "short", body(bank, wallet, "1", "GHS", "")), 400);
        json(send(owner, post(TRANSFERS), body(bank, wallet, "1", "GHS", "")), 400);

        assertThat(json(read(owner, TRANSFERS), 200).path("totalItems").asInt()).isZero();
        assertThat(balance(bank)).isEqualByComparingTo("100");
        assertThat(balance(wallet)).isEqualByComparingTo("5");
    }

    @Test
    void anotherTenantCannotUseOrSeeAnything() throws Exception {
        String bank = createAccount(owner, "Bank", "GHS", "100", "ASSET");
        String wallet = createAccount(owner, "Wallet", "GHS", "0", "ASSET");
        String otherAccount = createAccount(other, "Other", "GHS", "50", "ASSET");
        JsonNode transfer = json(transfer(owner, key(), body(bank, wallet, "10", "GHS", "")), 201);
        String identifiers = ",\"tenantId\":\"" + owner.tenantId() + "\",\"actorId\":\"" + owner.userId() + "\"";

        json(transfer(other, key(), body(bank, otherAccount, "1", "GHS", identifiers)), 404);
        json(transfer(other, key(), body(otherAccount, bank, "1", "GHS", identifiers)), 404);
        json(transfer(other, key(), body(bank, wallet, "1", "GHS", identifiers)), 404);
        json(read(other, TRANSFERS + "/" + transfer.path("id").asText()), 404);
        assertThat(json(read(other, TRANSFERS), 200).path("totalItems").asInt()).isZero();

        assertThat(balance(bank)).isEqualByComparingTo("90");
        assertThat(balance(otherAccount)).isEqualByComparingTo("50");
    }

    @Test
    void aSessionAndACsrfTokenAreRequired() throws Exception {
        String bank = createAccount(owner, "Bank", "GHS", "100", "ASSET");
        String wallet = createAccount(owner, "Wallet", "GHS", "0", "ASSET");
        String body = body(bank, wallet, "1", "GHS", "");

        assertThat(mockMvc.perform(get(TRANSFERS)).andReturn().getResponse().getStatus()).isEqualTo(401);
        assertThat(mockMvc.perform(post(TRANSFERS).with(csrf()).header("Idempotency-Key", key())
                .contentType(APPLICATION_JSON).content(body)).andReturn().getResponse().getStatus()).isEqualTo(401);
        assertThat(mockMvc.perform(post(TRANSFERS).with(user(owner)).header("Idempotency-Key", key())
                .contentType(APPLICATION_JSON).content(body)).andReturn().getResponse().getStatus()).isEqualTo(403);
        assertThat(balance(bank)).isEqualByComparingTo("100");
    }

    @Test
    void aFailureOnTheSecondAccountRollsBackTheFirst() throws Exception {
        String bank = createAccount(owner, "Bank", "GHS", "10", "ASSET");
        String full = createAccount(owner, "Full", "GHS", "9999999999999999", "ASSET");
        long audits = count("SELECT COUNT(*) FROM ledger_audit_events");
        long ledgerEntries = count("SELECT COUNT(*) FROM ledger_entries");

        assertThat(json(transfer(owner, key(), body(bank, full, "1", "GHS", "")), 400).path("detail").asText())
                .contains("too large");

        assertThat(balance(bank)).isEqualByComparingTo("10");
        assertThat(balance(full)).isEqualByComparingTo("9999999999999999");
        assertThat(count("SELECT COUNT(*) FROM ledger_entries")).isEqualTo(ledgerEntries);
        assertThat(count("SELECT COUNT(*) FROM ledger_audit_events")).isEqualTo(audits);
    }

    @Test
    void simultaneousTransfersCannotSpendTheSameMoneyTwice() throws Exception {
        String bank = createAccount(owner, "Bank", "GHS", "100", "ASSET");
        String wallet = createAccount(owner, "Wallet", "GHS", "0", "ASSET");

        List<Object> results = runTogether(8, attempt -> transactionService.transfer(command(bank, wallet, key(), "30")));

        assertThat(results.stream().filter(RecordedTransfer.class::isInstance)).hasSize(3);
        assertThat(results.stream().filter(TransactionException.class::isInstance)).hasSize(5);
        assertThat(balance(bank)).isEqualByComparingTo("10");
        assertThat(balance(wallet)).isEqualByComparingTo("90");
    }

    @Test
    void simultaneousDuplicatesMoveTheMoneyOnce() throws Exception {
        String bank = createAccount(owner, "Bank", "GHS", "100", "ASSET");
        String wallet = createAccount(owner, "Wallet", "GHS", "0", "ASSET");
        String key = key();

        List<Object> results = runTogether(8, attempt -> transactionService.transfer(command(bank, wallet, key, "25")));

        assertThat(results).allSatisfy(result -> assertThat(result).isInstanceOf(RecordedTransfer.class));
        assertThat(results.stream().map(RecordedTransfer.class::cast).filter(result -> !result.replayed())).hasSize(1);
        assertThat(results.stream().map(result -> ((RecordedTransfer) result).transfer().id()).distinct()).hasSize(1);
        assertThat(balance(wallet)).isEqualByComparingTo("25");
    }

    @Test
    void oppositeTransfersRunningTogetherAllSucceed() throws Exception {
        String bank = createAccount(owner, "Bank", "GHS", "100", "ASSET");
        String wallet = createAccount(owner, "Wallet", "GHS", "100", "ASSET");

        List<Object> results = runTogether(12, attempt -> transactionService.transfer(attempt % 2 == 0
                ? command(bank, wallet, key(), "3")
                : command(wallet, bank, key(), "2")));

        assertThat(results).allSatisfy(result -> assertThat(result).isInstanceOf(RecordedTransfer.class));
        assertThat(balance(bank)).isEqualByComparingTo("94");
        assertThat(balance(wallet)).isEqualByComparingTo("106");
    }

    @Test
    void transfersAreNeitherIncomeNorExpensesNorSavings() throws Exception {
        String bank = createAccount(owner, "Bank", "GHS", "1000", "ASSET");
        String wallet = createAccount(owner, "Wallet", "GHS", "0", "ASSET");
        for (String[] entry : new String[][] {{"INCOME", "200"}, {"EXPENSE", "50"}}) {
            json(send(owner, post("/api/v1/transactions").header("Idempotency-Key", key()),
                    "{\"type\":\"" + entry[0] + "\",\"accountId\":\"" + bank + "\",\"amount\":" + entry[1]
                            + ",\"currency\":\"GHS\",\"description\":\"x\",\"occurredOn\":\"2026-03-14\"}"), 201);
        }
        JsonNode goal = json(send(owner, post("/api/v1/savings-goals").header("Idempotency-Key", key()),
                "{\"name\":\"Laptop\",\"targetAmount\":900,\"currency\":\"GHS\",\"targetDate\":\""
                        + LocalDate.now().plusYears(1) + "\",\"fundingAccountId\":\"" + bank + "\"}"), 201);
        json(send(owner, post("/api/v1/savings-goals/" + goal.path("id").asText() + "/contributions")
                        .header("Idempotency-Key", key()),
                "{\"accountId\":\"" + bank + "\",\"amount\":80,\"currency\":\"GHS\",\"occurredOn\":\"2026-03-14\"}"), 201);
        JsonNode before = dashboard();

        JsonNode transfer = json(transfer(owner, key(), body(bank, wallet, "300", "GHS", "")), 201);

        JsonNode after = dashboard();
        for (String figure : List.of("balance", "income", "expenses", "netCashFlow", "saved", "spending", "series")) {
            assertThat(after.path(figure)).as(figure).isEqualTo(before.path(figure));
        }
        assertThat(after.path("income").asText()).isEqualTo("200");
        assertThat(after.path("saved").asText()).isEqualTo("80");
        assertThat(balance(bank)).isEqualByComparingTo("770");
        assertThat(balance(wallet)).isEqualByComparingTo("300");
        // The savings contribution is also a TRANSFER posting, but not one between accounts.
        assertThat(json(read(owner, TRANSFERS), 200).path("items").findValuesAsText("id"))
                .containsExactly(transfer.path("id").asText());
    }

    @Test
    void historyIsNewestFirstPagedAndVisibleFromBothAccounts() throws Exception {
        String bank = createAccount(owner, "Bank", "GHS", "100", "ASSET");
        String wallet = createAccount(owner, "Wallet", "GHS", "0", "ASSET");
        for (String day : List.of("-10", "-12", "-11")) {
            json(transfer(owner, key(), body(bank, wallet, day.substring(1), "GHS", "").replace("-14", day)), 201);
        }

        JsonNode first = json(read(owner, TRANSFERS + "?size=2"), 200);
        assertThat(first.path("items").findValuesAsText("amount")).containsExactly("12", "11");
        assertThat(first.path("totalItems").asInt()).isEqualTo(3);
        assertThat(json(read(owner, TRANSFERS + "?size=2&page=1"), 200).path("items").findValuesAsText("amount"))
                .containsExactly("10");
        JsonNode newest = first.path("items").get(0);
        assertThat(json(read(owner, TRANSFERS + "/" + newest.path("id").asText()), 200)).isEqualTo(newest);
        json(read(owner, TRANSFERS + "?size=101"), 400);
        json(read(owner, TRANSFERS + "?page=-1"), 400);
        json(read(owner, TRANSFERS + "/" + UUID.randomUUID()), 404);

        String transactions = "/api/v1/transactions?type=TRANSFER";
        assertThat(json(read(owner, transactions + "&accountId=" + bank), 200).path("items")
                .findValuesAsText("direction")).containsOnly("OUT").hasSize(3);
        assertThat(json(read(owner, transactions + "&accountId=" + wallet), 200).path("items")
                .findValuesAsText("direction")).containsOnly("IN").hasSize(3);
        assertThat(json(read(owner, transactions), 200).path("totalItems").asInt()).isEqualTo(6);
        JsonNode single = json(read(owner, "/api/v1/transactions/" + newest.path("id").asText()), 200);
        assertThat(single.path("direction").asText()).isEqualTo("OUT");
        assertThat(single.path("reversible").asBoolean()).isFalse();
    }

    @Test
    void aPostedTransferCannotBeChangedOrDeleted() throws Exception {
        String bank = createAccount(owner, "Bank", "GHS", "100", "ASSET");
        String wallet = createAccount(owner, "Wallet", "GHS", "0", "ASSET");
        JsonNode transfer = json(transfer(owner, key(), body(bank, wallet, "10", "GHS", "")), 201);

        assertThatThrownBy(() -> jdbcTemplate.update(
                "UPDATE financial_transactions SET external_reference = 'x' WHERE id = ?", idBytes(transfer)))
                .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> jdbcTemplate.update(
                "DELETE FROM ledger_entries WHERE transaction_id = ?", idBytes(transfer)))
                .isInstanceOf(DataAccessException.class);
        json(send(owner, post("/api/v1/transactions/" + transfer.path("id").asText() + "/reversal")
                .header("Idempotency-Key", key()), null), 409);
    }

    private JsonNode dashboard() throws Exception {
        return json(read(owner, "/api/v1/dashboard?from=2026-03-01&to=2026-03-31"), 200).path("currencies").get(0);
    }

    private TransferCommand command(String source, String destination, String key, String amount) {
        return new TransferCommand(owner.tenantId(), owner.userId(), key, UUID.fromString(source),
                UUID.fromString(destination), new BigDecimal(amount), "GHS", null, null, DATE);
    }

    /** Starts every call at once and returns each result or the exception it threw. */
    private static List<Object> runTogether(int count, IntFunction<Object> action) throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(count);
        try {
            CountDownLatch start = new CountDownLatch(1);
            List<Future<Object>> futures = new ArrayList<>();
            for (int attempt = 0; attempt < count; attempt++) {
                int number = attempt;
                futures.add(executor.submit(() -> {
                    start.await();
                    try {
                        return action.apply(number);
                    } catch (RuntimeException exception) {
                        return exception;
                    }
                }));
            }
            start.countDown();
            List<Object> results = new ArrayList<>();
            for (Future<Object> future : futures) {
                results.add(future.get(60, TimeUnit.SECONDS));
            }
            return results;
        } finally {
            executor.shutdownNow();
        }
    }

    private static String body(String source, String destination, String amount, String currency, String extra) {
        return "{\"sourceAccountId\":\"" + source + "\",\"destinationAccountId\":\"" + destination
                + "\",\"amount\":" + amount + ",\"currency\":\"" + currency + "\",\"occurredOn\":\"2026-03-14\""
                + extra + "}";
    }

    private MockHttpServletResponse transfer(FinwatchUserPrincipal principal, String key, String body)
            throws Exception {
        return send(principal, post(TRANSFERS).header("Idempotency-Key", key), body);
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
        String body = response.getContentAsString(StandardCharsets.UTF_8);
        assertThat(response.getStatus()).as(body).isEqualTo(expectedStatus);
        return objectMapper.readTree(body);
    }

    private List<String> entries(JsonNode transfer) {
        return jdbcTemplate.queryForList(
                "SELECT CONCAT(account.name, ' ', entry.side, ' ', entry.amount) FROM ledger_entries entry "
                        + "JOIN ledger_accounts ledger ON ledger.id = entry.ledger_account_id "
                        + "JOIN financial_accounts account ON account.id = ledger.financial_account_id "
                        + "WHERE entry.transaction_id = ? ORDER BY entry.line_number",
                String.class, idBytes(transfer));
    }

    private BigDecimal balance(String account) {
        return jdbcTemplate.queryForObject("SELECT current_balance FROM financial_accounts WHERE id = ?",
                BigDecimal.class, bytes(UUID.fromString(account)));
    }

    private long count(String sql, Object... parameters) {
        Long value = jdbcTemplate.queryForObject(sql, Long.class, parameters);
        return value == null ? 0 : value;
    }

    private static byte[] idBytes(JsonNode transfer) {
        return bytes(UUID.fromString(transfer.path("id").asText()));
    }

    private static String key() {
        return UUID.randomUUID().toString();
    }

    private String createAccount(
            FinwatchUserPrincipal principal, String name, String currency, String balance, String accountClass)
            throws Exception {
        return json(send(principal, post("/api/v1/accounts"), "{\"name\":\"" + name + "\",\"type\":\"BANK\","
                + "\"accountClass\":\"" + accountClass + "\",\"currency\":\"" + currency + "\",\"currentBalance\":"
                + balance + ",\"includeInTracking\":true}"), 201).path("id").asText();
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
