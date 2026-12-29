package com.finwatch;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.finwatch.account.domain.AccountType;
import com.finwatch.identity.application.FinwatchUserPrincipal;
import com.finwatch.providers.application.ProviderException.Problem;
import com.finwatch.providers.contract.PageBank;
import com.finwatch.providers.contract.TestProvider;
import com.finwatch.providers.contract.TestProvider.Account;
import com.finwatch.providers.contract.WindowBank;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.util.UriComponentsBuilder;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;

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

/** Two made-up providers and four made-up banks, which exist only in this test. No money may count twice. */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(properties = {
        "finwatch.legal.privacy-version=policy-1",
        "finwatch.frontend-url=https://finwatch.test",
        "finwatch.provider-token-keys=test:MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY="})
@AutoConfigureMockMvc
class ReconciliationIntegrationTest {
    private static final String CONNECTIONS = "/api/v1/connections";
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
        PageBank pageBank() {
            return new PageBank();
        }

        @Bean
        WindowBank windowBank() {
            return new WindowBank();
        }
    }

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private ObjectMapper json;
    @Autowired
    private PageBank page;
    @Autowired
    private WindowBank window;

    private FinwatchUserPrincipal owner;
    private FinwatchUserPrincipal other;

    @BeforeEach
    void start() {
        for (String provider : List.of("pagebank", "windowbank")) {
            jdbc.update("INSERT INTO integration_providers (code, name, kind, enabled, stage, sign_in_type, evidence_url, "
                    + "checked_on) VALUES (?, ?, 'FINANCIAL_DATA', TRUE, 'PRODUCTION', 'BANK_PAGE', 'https://test', "
                    + "'2026-01-01') ON DUPLICATE KEY UPDATE stage = 'PRODUCTION', sign_in_type = 'BANK_PAGE'",
                    provider, provider);
            for (String country : List.of("GH", "KE")) {
                jdbc.update("INSERT IGNORE INTO country_integration_providers VALUES (?, ?, TRUE)", country, provider);
            }
        }
        institution("GH", "one", "pagebank", 1);
        institution("GH", "one", "windowbank", 2);
        institution("GH", "two", "pagebank", 1);
        institution("GH", "three", "windowbank", 1);
        institution("KE", "four", "windowbank", 1);
        page.reset();
        window.reset();
        owner = createUser("owner");
        other = createUser("other");
    }

    /** Whatever happened, the ledger must balance and the kept balances must equal it. */
    @AfterEach
    void theLedgerStillBalances() {
        assertThat(count("SELECT COUNT(*) FROM v_ledger_balance_reconciliation WHERE difference <> 0")).isZero();
        assertThat(count("SELECT COUNT(*) FROM (SELECT transaction_id FROM ledger_entries GROUP BY transaction_id "
                + "HAVING SUM(IF(side = 'DEBIT', amount, -amount)) <> 0) uneven")).isZero();
    }

    // Phase 1: providers, institutions, countries and consent

    @Test
    void oneProviderCanServeSeveralBanksAndEachHasItsOwnConsent() throws Exception {
        page.account("A", AccountType.BANK, "11112222", "100");
        JsonNode one = connect(owner, "one");
        JsonNode two = connect(owner, "two");

        assertThat(read(owner, "")).hasSize(2);
        assertThat(count("SELECT COUNT(DISTINCT institution_code) FROM consents WHERE status = 'ACTIVE' AND tenant_id = ?",
                tenant(owner))).isEqualTo(2);
        send(owner, delete(path(one)), null, 204);
        JsonNode left = read(owner, "");
        assertThat(left).hasSize(1);
        assertThat(left.get(0).path("id")).isEqualTo(two.path("id"));
        assertThat(choose(owner, two, Map.of()).path("lastError").isNull()).isTrue();
        // A consent for one bank opens no other.
        assertThatThrownBy(() -> jdbc.update("UPDATE consents SET institution_code = 'one' WHERE status = 'ACTIVE' "
                + "AND tenant_id = ?", tenant(owner))).isInstanceOf(DataAccessException.class);
    }

    @Test
    void usesTheNextProviderWhenThePreferredOneIsNotReady() throws Exception {
        window.account("A", AccountType.BANK, null, "100");
        page.ready = false;
        JsonNode connection = connect(owner, "one");
        assertThat(jdbc.queryForObject("SELECT provider_code FROM provider_connections WHERE tenant_id = ?",
                String.class, tenant(owner))).isEqualTo("windowbank");
        assertThat(connection.path("accounts")).hasSize(1);

        // Once connected, the bank stays with its provider.
        page.ready = true;
        window.problem = Problem.AUTHORIZATION_ENDED;
        assertThat(update(owner, connection).path("status").asText()).isEqualTo("NEEDS_RECONNECTING");
        window.problem = null;
        assertThat(connect(owner, "one").path("id")).isEqualTo(connection.path("id"));
        window.ready = false;
        assertThat(status("one", null)).isEqualTo("ACTIVE");
    }

    @Test
    void offersOnlyWhatIsCheckedAndSignedInAtTheBank() throws Exception {
        assertThat(status("three", null)).isEqualTo("ACTIVE");
        assertThat(read(owner, "/institutions").findValuesAsText("providerName")).contains("windowbank", "null");
        for (String stage : List.of("UNSUPPORTED", "RESEARCH", "SANDBOX", "UAT")) {
            jdbc.update("UPDATE provider_institutions SET stage = ? WHERE institution_code = 'three'", stage);
            assertThat(status("three", null)).as(stage).isEqualTo("REGISTERED");
            start(owner, "three", null, 409);
        }
        jdbc.update("UPDATE provider_institutions SET stage = 'SUSPENDED' WHERE institution_code = 'three'");
        assertThat(status("three", null)).isEqualTo("TEMPORARILY_UNAVAILABLE");
        jdbc.update("UPDATE provider_institutions SET stage = 'PRODUCTION' WHERE institution_code = 'three'");
        jdbc.update("UPDATE integration_providers SET sign_in_type = 'PROVIDER_PAGE' WHERE code = 'windowbank'");
        assertThat(status("three", null)).isEqualTo("TEMPORARILY_UNAVAILABLE");
        start(owner, "three", null, 409);
        assertThatThrownBy(() -> jdbc.update("UPDATE provider_institutions SET evidence_url = NULL "
                + "WHERE institution_code = 'three'")).isInstanceOf(DataAccessException.class);
    }

    @Test
    void stopsReadingAsSoonAsABankIsSuspended() throws Exception {
        page.account("A", AccountType.BANK, null, "100");
        JsonNode connection = choose(owner, connect(owner, "two"), Map.of());
        jdbc.update("UPDATE provider_institutions SET stage = 'SUSPENDED' WHERE institution_code = 'two'");
        page.calls.clear();
        assertThat(update(owner, connection).path("lastError").asText()).isEqualTo("UNAVAILABLE");
        assertThat(page.calls).isEmpty();
        jdbc.update("UPDATE provider_institutions SET stage = 'PRODUCTION' WHERE institution_code = 'two'");
    }

    @Test
    void connectsABankInAnotherCountry() throws Exception {
        window.account("K", AccountType.MOBILE_MONEY, null, "75");
        JsonNode countries = read(owner, "/countries");
        Map<String, Integer> connectable = new java.util.HashMap<>();
        countries.forEach(item -> connectable.put(item.path("code").asText(), item.path("connectable").asInt()));
        assertThat(connectable).containsEntry("KE", 1).containsEntry("GH", 3).containsEntry("NG", 0);
        assertThat(status("four", "KE")).isEqualTo("ACTIVE");
        assertThat(status("four", null)).isNull();
        start(owner, "four", null, 404);

        JsonNode connection = choose(owner, finish(owner, start(owner, "four", "KE", 201)), Map.of());
        assertThat(connection.path("countryCode").asText()).isEqualTo("KE");
        assertThat(connection.path("accounts").get(0).path("finwatchBalance").asText()).isEqualTo("75");
        start(owner, "four", "KE", 409);
    }

    @Test
    void aWindowAndAPermanentIdWorkAndNeitherIsShown() throws Exception {
        window.account("W", AccountType.BANK, null, "10");
        JsonNode started = start(owner, "three", null, 201);
        assertThat(started.path("authorizationPage").isNull()).isTrue();
        assertThat(started.path("window").path("publicKey").asText()).isEqualTo("public");
        JsonNode connection = choose(owner, finish(owner, started), Map.of());
        assertThat(connection.toString()).doesNotContain("permanent-");
        assertThat(jdbc.queryForObject("SELECT sealed_grant FROM provider_connection_secrets WHERE tenant_id = ?",
                String.class, tenant(owner))).startsWith("test:").doesNotContain("permanent-");
        assertThat(jdbc.queryForObject("SELECT sealed_position FROM linked_accounts WHERE tenant_id = ?",
                String.class, tenant(owner))).startsWith("test:");
    }

    // Phase 2: joining, matching, transfers, corrections and balances

    @Test
    void joiningAnExistingAccountKeepsItsBalanceAndDoesNotRepeatWhatWasTyped() throws Exception {
        UUID mine = account(owner, "My bank", "500");
        record(owner, mine, "EXPENSE", "20", 5);
        record(owner, mine, "EXPENSE", "30", 6);
        page.account("A", AccountType.BANK, null, "450")
                .line("typed", "-20", TODAY.minusDays(5), "Shop", null)
                .line("dayLater", "-30", TODAY.minusDays(5), "Shop", null)
                .line("missing", "-7", TODAY.minusDays(9), "Bus", null);

        JsonNode connection = connect(owner, "two");
        JsonNode account = choose(owner, connection, Map.of(linked(connection), mine)).path("accounts").get(0);

        assertThat(account.path("financialAccountId").asText()).isEqualTo(mine.toString());
        assertThat(count("SELECT COUNT(*) FROM financial_accounts WHERE tenant_id = ?", tenant(owner))).isEqualTo(1);
        assertThat(balance(mine)).isEqualByComparingTo("450");
        assertThat(expenses(owner)).isEqualByComparingTo("57");
        assertThat(account.path("reconciliation").asText()).isEqualTo("AGREES");
        JsonNode review = onlyReview(owner);
        assertThat(review.path("reason").asText()).isEqualTo("POSSIBLE_DUPLICATE");
        assertThat(review.path("record").path("amount").asText()).isEqualTo("-30");
        assertThat(review.path("record").path("id").asText()).isNotBlank();

        decide(owner, review, "CONFIRM", 204);
        assertThat(expenses(owner)).isEqualByComparingTo("57");
        assertThat(balance(mine)).isEqualByComparingTo("450");
        assertThat(jdbc.queryForObject("SELECT details FROM provider_connection_events WHERE tenant_id = ? "
                + "AND event_type = 'LINE_DECIDED'", String.class, tenant(owner)))
                .contains("POSSIBLE_DUPLICATE", "CONFIRM").doesNotContain("30", "Shop");
        update(owner, connection);
        assertThat(read(owner, "/review")).isEmpty();
        assertThat(expenses(owner)).isEqualByComparingTo("57");
    }

    @Test
    void joinsOnlyASuitableAccountOfTheSamePerson() throws Exception {
        page.account("A", AccountType.BANK, null, "10");
        JsonNode connection = connect(owner, "two");
        UUID theirs = account(other, "Theirs", "10");
        UUID dollars = account(owner, "Dollars", "10", "USD", "BANK");
        UUID cash = account(owner, "Cash", "10", "GHS", "CASH_WALLET");
        for (UUID wrong : List.of(theirs, dollars, cash, UUID.randomUUID())) {
            chooseAnswer(owner, connection, Map.of(linked(connection), wrong), 400);
        }
        UUID mine = account(owner, "Mine", "10");
        choose(owner, connection, Map.of(linked(connection), mine));
        JsonNode second = connect(owner, "one");
        chooseAnswer(owner, second, Map.of(linked(second), mine), 409);
    }

    @Test
    void aMoveBetweenTwoConnectedBanksIsOneTransfer() throws Exception {
        Account bank = page.account("A", AccountType.BANK, null, "1000");
        Account wallet = window.account("W", AccountType.MOBILE_MONEY, null, "50");
        JsonNode one = choose(owner, connect(owner, "two"), Map.of());
        JsonNode two = choose(owner, connect(owner, "three"), Map.of());

        bank.line("out", "-200", TODAY.minusDays(1), "To wallet", "REF-9").balance("800");
        wallet.line("in", "200", TODAY, "From bank", "ref-9").balance("250");
        // The bank alone cannot know, so its line is first an expense.
        update(owner, one);
        assertThat(expenses(owner)).isEqualByComparingTo("200");
        JsonNode after = update(owner, two);
        assertThat(after.path("accounts").get(0).path("reconciliation").asText()).isEqualTo("WAITING");
        JsonNode review = onlyReview(owner);
        assertThat(review.path("reason").asText()).isEqualTo("POSSIBLE_TRANSFER");
        decide(owner, review, "CONFIRM", 204);

        assertThat(expenses(owner)).isZero();
        assertThat(income(owner)).isZero();
        assertThat(count("SELECT COUNT(*) FROM financial_transactions WHERE transaction_type = 'TRANSFER' "
                + "AND tenant_id = ?", tenant(owner))).isEqualTo(1);
        for (JsonNode connection : read(owner, "")) {
            assertThat(connection.path("accounts").get(0).path("reconciliation").asText()).isEqualTo("AGREES");
        }
        update(owner, one);
        update(owner, two);
        assertThat(read(owner, "/review")).isEmpty();
        assertThat(expenses(owner)).isZero();
    }

    @Test
    void theSameReferenceOnBothSidesNeedsNoQuestionEvenBeforeTheOpeningBalance() throws Exception {
        page.account("A", AccountType.BANK, null, "20").line("out", "-200", TODAY.minusDays(2), "Move", "REF-1");
        // Both are read for the first time in one update, so neither is recorded yet.
        page.account("B", AccountType.SAVINGS, null, "300").line("in", "200", TODAY.minusDays(1), "Move", "REF-1");
        JsonNode connection = chooseAll(owner, connect(owner, "two"));

        assertThat(read(owner, "/review")).isEmpty();
        assertThat(expenses(owner)).isZero();
        assertThat(income(owner)).isZero();
        assertThat(connection.path("accounts").findValuesAsText("finwatchBalance")).containsExactlyInAnyOrder("20", "300");
        assertThat(connection.path("accounts").findValuesAsText("reconciliation")).containsOnly("AGREES");
    }

    @Test
    void equalAmountsWithoutAReferenceWaitAndCountNowhereUntilDecided() throws Exception {
        Account a = page.account("A", AccountType.BANK, null, "100");
        Account b = page.account("B", AccountType.BANK, null, "100");
        JsonNode connection = chooseAll(owner, connect(owner, "two"));
        a.line("a1", "-50", TODAY, "Shop", null).balance("50");
        b.line("b1", "50", TODAY, "Gift", null).balance("150");
        connection = update(owner, connection);

        JsonNode both = read(owner, "/review");
        assertThat(both).hasSize(2);
        // Each names the other, so that the page can ask one question.
        assertThat(both.get(0).path("otherLine").path("id")).isEqualTo(both.get(1).path("id"));
        assertThat(both.get(1).path("otherLine").path("id")).isEqualTo(both.get(0).path("id"));
        assertThat(expenses(owner)).isZero();
        assertThat(income(owner)).isZero();
        assertThat(connection.path("accounts").findValuesAsText("reconciliation")).containsOnly("WAITING");

        decide(owner, read(owner, "/review").get(0), "SEPARATE", 204);
        assertThat(read(owner, "/review")).isEmpty();
        assertThat(expenses(owner)).isEqualByComparingTo("50");
        assertThat(income(owner)).isEqualByComparingTo("50");
        update(owner, connection);
        assertThat(read(owner, "/review")).isEmpty();
    }

    @Test
    void aLineThePersonIgnoresStaysOut() throws Exception {
        Account a = page.account("A", AccountType.BANK, null, "100");
        page.account("B", AccountType.BANK, null, "100").line("b1", "50", TODAY, "Gift", null);
        JsonNode connection = chooseAll(owner, connect(owner, "two"));
        BigDecimal before = income(owner);
        a.line("a1", "-50", TODAY, "Shop", null);
        update(owner, connection);
        decide(owner, onlyReview(owner), "IGNORE", 204);
        update(owner, connection);
        assertThat(read(owner, "/review")).isEmpty();
        assertThat(expenses(owner)).isZero();
        assertThat(income(owner)).isEqualByComparingTo(before);
    }

    @Test
    void aPendingLineIsRecordedOnceWhenItBecomesFinalUnderAnotherId() throws Exception {
        for (TestProvider provider : List.of(page, window)) {
            Account account = provider.account("P", AccountType.BANK, null, "100");
            JsonNode connection = choose(owner, connect(owner, provider == page ? "two" : "three"), Map.of());
            BigDecimal before = expenses(owner);
            account.pending("hold", "-9", TODAY, "Fuel");
            update(owner, connection);
            assertThat(expenses(owner)).isEqualByComparingTo(before);

            account.withdraw("hold").line("final", "-9", TODAY, "Fuel station", null).balance("91");
            JsonNode after = update(owner, connection);
            update(owner, connection);
            assertThat(expenses(owner)).isEqualByComparingTo(before.add(new BigDecimal("9")));
            assertThat(after.path("accounts").get(0).path("reconciliation").asText()).isEqualTo("AGREES");
            assertThat(read(owner, "/review")).isEmpty();
        }
    }

    @Test
    void aCorrectionOrWithdrawalChangesNothingUntilThePersonAgrees() throws Exception {
        for (TestProvider provider : List.of(page, window)) {
            Account account = provider.account("C", AccountType.BANK, null, "100");
            JsonNode connection = choose(owner, connect(owner, provider == page ? "two" : "three"), Map.of());
            BigDecimal before = expenses(owner);
            account.line("c1", "-10", TODAY.minusDays(1), "Shop", null)
                    .line("c2", "-4", TODAY.minusDays(1), "Bus", null).balance("86");
            update(owner, connection);

            account.line("c1", "-12", TODAY.minusDays(1), "Shop", null).withdraw("c2").balance("88");
            JsonNode after = update(owner, connection);
            assertThat(expenses(owner)).isEqualByComparingTo(before.add(new BigDecimal("14")));
            assertThat(after.path("accounts").get(0).path("reconciliation").asText()).isEqualTo("WAITING");
            JsonNode reviews = read(owner, "/review");
            assertThat(reviews.findValuesAsText("reason")).containsExactlyInAnyOrder("CHANGED", "WITHDRAWN");
            for (JsonNode review : reviews) {
                decide(owner, review, "IGNORE", 400);
                decide(owner, review, "CONFIRM", 204);
                decide(owner, review, "CONFIRM", 404);
            }
            after = update(owner, connection);
            assertThat(net(owner, "EXPENSE")).isEqualByComparingTo(before.add(new BigDecimal("12")));
            assertThat(after.path("accounts").get(0).path("reconciliation").asText()).isEqualTo("AGREES");
            assertThat(read(owner, "/review")).isEmpty();
            // The first record is still there, reversed.
            assertThat(count("SELECT COUNT(*) FROM financial_transactions WHERE transaction_type = 'REVERSAL' "
                    + "AND tenant_id = ?", tenant(owner))).isPositive();
            send(owner, delete(path(connection)), null, 204);
        }
    }

    @Test
    void aChangeThePersonDeclinesIsNotAskedAboutAgain() throws Exception {
        Account account = page.account("A", AccountType.BANK, null, "100");
        JsonNode connection = choose(owner, connect(owner, "two"), Map.of());
        account.line("k1", "-10", TODAY, "Shop", null).line("k2", "-3", TODAY, "Bus", null);
        update(owner, connection);
        account.line("k1", "-11", TODAY, "Shop", null).withdraw("k2");
        update(owner, connection);
        for (JsonNode review : read(owner, "/review")) {
            decide(owner, review, "SEPARATE", 204);
        }
        update(owner, connection);
        assertThat(read(owner, "/review")).isEmpty();
        assertThat(expenses(owner)).isEqualByComparingTo("13");
    }

    @Test
    void moneyGivenBackIsNotIncome() throws Exception {
        Account account = page.account("A", AccountType.BANK, null, "100");
        JsonNode connection = choose(owner, connect(owner, "two"), Map.of());
        account.line("r1", "-40", TODAY.minusDays(1), "Shop", null).balance("60");
        update(owner, connection);
        account.line("r2", "40", TODAY, "REVERSAL Shop", null).balance("100");
        update(owner, connection);
        JsonNode review = onlyReview(owner);
        assertThat(review.path("reason").asText()).isEqualTo("POSSIBLE_REVERSAL");
        assertThat(income(owner)).isZero();
        decide(owner, review, "CONFIRM", 204);
        JsonNode after = update(owner, connection);
        assertThat(income(owner)).isZero();
        assertThat(net(owner, "EXPENSE")).isZero();
        assertThat(after.path("accounts").get(0).path("reconciliation").asText()).isEqualTo("AGREES");
    }

    @Test
    void twoRefundsForOnePaymentDoNotBothCancelIt() throws Exception {
        Account account = page.account("A", AccountType.BANK, null, "100");
        JsonNode connection = choose(owner, connect(owner, "two"), Map.of());
        account.line("p", "-40", TODAY.minusDays(1), "Shop", null)
                .line("r1", "40", TODAY, "Refund", null).line("r2", "40", TODAY, "Refund", null).balance("140");
        update(owner, connection);
        JsonNode reviews = read(owner, "/review");
        assertThat(reviews).hasSize(2);
        decide(owner, reviews.get(0), "CONFIRM", 204);

        // The second one has nothing left to cancel, so it is money in.
        assertThat(read(owner, "/review")).isEmpty();
        assertThat(expenses(owner)).isZero();
        assertThat(income(owner)).isEqualByComparingTo("40");
        JsonNode after = update(owner, connection).path("accounts").get(0);
        assertThat(after.path("reconciliation").asText()).isEqualTo("AGREES");
    }

    @Test
    void savingsMadeInsideFinwatchAreNotTakenForABankPayment() throws Exception {
        Account account = page.account("A", AccountType.BANK, null, "100");
        JsonNode connection = choose(owner, connect(owner, "two"), Map.of());
        String own = connection.path("accounts").get(0).path("financialAccountId").asText();
        String goal = json(send(owner, post("/api/v1/savings-goals")
                .header("Idempotency-Key", UUID.randomUUID().toString()), "{\"name\":\"Laptop\",\"targetAmount\":900,"
                + "\"currency\":\"GHS\",\"targetDate\":\"" + TODAY.plusYears(1) + "\",\"fundingAccountId\":\"" + own
                + "\"}", 201)).path("id").asText();
        send(owner, post("/api/v1/savings-goals/" + goal + "/contributions")
                .header("Idempotency-Key", UUID.randomUUID().toString()), "{\"accountId\":\"" + own
                + "\",\"amount\":25,\"currency\":\"GHS\",\"occurredOn\":\"" + TODAY + "\"}", 201);
        account.line("s1", "-25", TODAY, "Shop", null).balance("75");
        JsonNode after = update(owner, connection).path("accounts").get(0);

        assertThat(expenses(owner)).isEqualByComparingTo("25");
        assertThat(after.path("finwatchBalance").asText()).isEqualTo("50");
        assertThat(after.path("setAside").asText()).isEqualTo("25");
        assertThat(after.path("reconciliation").asText()).isEqualTo("AGREES");
    }

    @Test
    void anUnexplainedDifferenceIsShownAndNeverCorrected() throws Exception {
        Account account = page.account("A", AccountType.BANK, null, "100");
        JsonNode connection = choose(owner, connect(owner, "two"), Map.of());
        account.balance("93.50");
        JsonNode after = update(owner, connection).path("accounts").get(0);
        assertThat(after.path("reconciliation").asText()).isEqualTo("DIFFERENT");
        assertThat(after.path("difference").asText()).isEqualTo("-6.5");
        assertThat(after.path("finwatchBalance").asText()).isEqualTo("100");
        assertThat(count("SELECT COUNT(*) FROM financial_transactions WHERE tenant_id = ? "
                + "AND transaction_type <> 'OPENING_BALANCE'", tenant(owner))).isZero();

        jdbc.update("UPDATE linked_accounts SET balance_as_of = NOW(6) - INTERVAL 4 DAY WHERE tenant_id = ?", tenant(owner));
        assertThat(read(owner, "").get(0).path("accounts").get(0).path("reconciliation").asText()).isEqualTo("UNKNOWN");
        assertThat(count("SELECT COUNT(*) FROM external_balances WHERE tenant_id = ?", tenant(owner))).isEqualTo(2);
    }

    @Test
    void aPausedAccountCatchesUpLater() throws Exception {
        Account account = page.account("A", AccountType.BANK, null, "100");
        JsonNode connection = choose(owner, connect(owner, "two"), Map.of());
        byte[] own = bytes(UUID.fromString(connection.path("accounts").get(0).path("financialAccountId").asText()));
        jdbc.update("UPDATE financial_accounts SET status = 'INACTIVE' WHERE id = ?", (Object) own);
        account.line("p1", "-10", TODAY, "Shop", null);
        update(owner, connection);
        assertThat(expenses(owner)).isZero();
        jdbc.update("UPDATE financial_accounts SET status = 'ACTIVE' WHERE id = ?", (Object) own);
        update(owner, connection);
        assertThat(expenses(owner)).isEqualByComparingTo("10");
    }

    @Test
    void disconnectingForgetsTheTextAndConnectingAgainRepeatsNothing() throws Exception {
        page.account("A", AccountType.BANK, null, "90").line("d1", "-10", TODAY.minusDays(1), "Private shop", "REF");
        window.account("A2", AccountType.BANK, null, "90").line("other-id", "-10", TODAY.minusDays(1), "Shop", null);
        JsonNode connection = choose(owner, connect(owner, "one"), Map.of());
        UUID own = UUID.fromString(connection.path("accounts").get(0).path("financialAccountId").asText());
        send(owner, delete(path(connection)), null, 204);
        assertThat(count("SELECT COUNT(*) FROM external_transactions WHERE tenant_id = ? "
                + "AND (description IS NOT NULL OR reference IS NOT NULL)", tenant(owner))).isZero();
        assertThat(count("SELECT COUNT(*) FROM external_balances WHERE tenant_id = ?", tenant(owner))).isZero();

        connection = connect(owner, "one");
        choose(owner, connection, Map.of(linked(connection), own));
        assertThat(expenses(owner)).isEqualByComparingTo("10");
        send(owner, delete(path(connection)), null, 204);

        // Even through another provider, which gives the same payment another ID.
        page.ready = false;
        connection = connect(owner, "one");
        choose(owner, connection, Map.of(linked(connection), own));
        assertThat(expenses(owner)).isEqualByComparingTo("10");
        assertThat(balance(own)).isEqualByComparingTo("90");
    }

    @Test
    void nobodyElseCanSeeOrDecideALine() throws Exception {
        UUID mine = account(owner, "My bank", "500");
        record(owner, mine, "EXPENSE", "20", 5);
        page.account("A", AccountType.BANK, null, "480").line("x", "-20", TODAY.minusDays(4), "Shop", null);
        JsonNode connection = connect(owner, "two");
        choose(owner, connection, Map.of(linked(connection), mine));
        JsonNode review = onlyReview(owner);

        assertThat(read(other, "/review")).isEmpty();
        decide(other, review, "CONFIRM", 404);
        assertThat(mockMvc.perform(get(CONNECTIONS + "/review")).andReturn().getResponse().getStatus()).isEqualTo(401);
        assertThat(mockMvc.perform(post(CONNECTIONS + "/review/" + review.path("id").asText()).with(user(owner))
                .contentType(APPLICATION_JSON).content("{\"decision\":\"CONFIRM\"}")).andReturn().getResponse().getStatus())
                .isEqualTo(403);
        decide(owner, review, "NONSENSE", 400);

        // The same equal amounts in two people's accounts never become a transfer.
        window.account("B", AccountType.BANK, null, "20").line("y", "20", TODAY.minusDays(4), "Gift", null);
        choose(other, connect(other, "three"), Map.of());
        assertThat(read(other, "/review")).isEmpty();
        assertThat(income(other)).isEqualByComparingTo("20");
    }

    private void institution(String country, String code, String provider, int preference) {
        jdbc.update("INSERT IGNORE INTO country_institutions (country_code, kind, name, code) VALUES (?, 'BANK', ?, ?)",
                country, "Bank " + code, code);
        jdbc.update("INSERT INTO provider_institutions (provider_code, country_code, institution_code, stage, preference, "
                + "evidence_url, checked_on) VALUES (?, ?, ?, 'PRODUCTION', ?, 'https://test', '2026-01-01') "
                + "ON DUPLICATE KEY UPDATE stage = 'PRODUCTION'", provider, country, code, preference);
    }

    private JsonNode start(FinwatchUserPrincipal person, String institution, String country, int status) throws Exception {
        return json(send(person, post(CONNECTIONS), "{\"institutionCode\":\"" + institution + "\","
                + (country == null ? "" : "\"countryCode\":\"" + country + "\",")
                + "\"scopes\":[\"READ_ACCOUNTS\",\"READ_BALANCES\",\"READ_TRANSACTIONS\"],\"policyVersion\":\"policy-1\"}",
                status));
    }

    private JsonNode finish(FinwatchUserPrincipal person, JsonNode started) throws Exception {
        String state = started.path("window").has("state") ? started.path("window").path("state").asText()
                : UriComponentsBuilder.fromUriString(started.path("authorizationPage").asText()).build()
                        .getQueryParams().getFirst("state");
        return json(send(person, post(CONNECTIONS + "/authorization"),
                "{\"state\":\"" + state + "\",\"code\":\"code\"}", 200));
    }

    private JsonNode connect(FinwatchUserPrincipal person, String institution) throws Exception {
        return finish(person, start(person, institution, null, 201));
    }

    /** Follows the first account. */
    private JsonNode choose(FinwatchUserPrincipal person, JsonNode connection, Map<UUID, UUID> joinTo) throws Exception {
        return chooseAnswer(person, connection, joinTo, 200);
    }

    private JsonNode chooseAnswer(FinwatchUserPrincipal person, JsonNode connection, Map<UUID, UUID> joinTo, int status)
            throws Exception {
        return json(send(person, put(path(connection) + "/accounts"), json.writeValueAsString(
                Map.of("accountIds", List.of(linked(connection)), "joinTo", joinTo)), status));
    }

    private JsonNode chooseAll(FinwatchUserPrincipal person, JsonNode connection) throws Exception {
        List<String> ids = new java.util.ArrayList<>();
        connection.path("accounts").forEach(account -> ids.add(account.path("id").asText()));
        return json(send(person, put(path(connection) + "/accounts"),
                json.writeValueAsString(Map.of("accountIds", ids)), 200));
    }

    private JsonNode update(FinwatchUserPrincipal person, JsonNode connection) throws Exception {
        jdbc.update("UPDATE provider_connections SET last_synced_at = last_synced_at - INTERVAL 1 HOUR WHERE id = ?",
                (Object) bytes(UUID.fromString(connection.path("id").asText())));
        return json(send(person, post(path(connection) + "/update"), null, 200));
    }

    private JsonNode read(FinwatchUserPrincipal person, String what) throws Exception {
        return json(send(person, get(CONNECTIONS + what), null, 200));
    }

    private JsonNode onlyReview(FinwatchUserPrincipal person) throws Exception {
        JsonNode reviews = read(person, "/review");
        assertThat(reviews).as(reviews.toString()).hasSize(1);
        return reviews.get(0);
    }

    private void decide(FinwatchUserPrincipal person, JsonNode review, String decision, int status) throws Exception {
        send(person, post(CONNECTIONS + "/review/" + review.path("id").asText()),
                "{\"decision\":\"" + decision + "\"}", status);
    }

    private String status(String institution, String country) throws Exception {
        for (JsonNode item : read(owner, "/institutions" + (country == null ? "" : "?country=" + country))) {
            if (item.path("code").asText().equals(institution)) {
                return item.path("status").asText();
            }
        }
        return null;
    }

    private UUID account(FinwatchUserPrincipal person, String name, String balance) throws Exception {
        return account(person, name, balance, "GHS", "BANK");
    }

    private UUID account(FinwatchUserPrincipal person, String name, String balance, String currency, String type)
            throws Exception {
        return UUID.fromString(json(send(person, post("/api/v1/accounts"), "{\"name\":\"" + name + "\",\"type\":\"" + type
                + "\",\"accountClass\":\"ASSET\",\"currency\":\"" + currency + "\",\"currentBalance\":" + balance
                + ",\"includeInTracking\":true}", 201)).path("id").asText());
    }

    private void record(FinwatchUserPrincipal person, UUID account, String type, String amount, int daysAgo)
            throws Exception {
        send(person, post("/api/v1/transactions").header("Idempotency-Key", UUID.randomUUID().toString()),
                "{\"type\":\"" + type + "\",\"accountId\":\"" + account + "\",\"amount\":" + amount
                        + ",\"currency\":\"GHS\",\"description\":\"Typed\",\"occurredOn\":\"" + TODAY.minusDays(daysAgo)
                        + "\"}", 201);
    }

    private static UUID linked(JsonNode connection) {
        return UUID.fromString(connection.path("accounts").get(0).path("id").asText());
    }

    private static String path(JsonNode connection) {
        return CONNECTIONS + "/" + connection.path("id").asText();
    }

    private BigDecimal balance(UUID account) {
        return jdbc.queryForObject("SELECT current_balance FROM financial_accounts WHERE id = ?", BigDecimal.class,
                (Object) bytes(account));
    }

    private BigDecimal expenses(FinwatchUserPrincipal person) {
        return net(person, "EXPENSE");
    }

    private BigDecimal income(FinwatchUserPrincipal person) {
        return net(person, "INCOME");
    }

    /** What reports count: posted records of this type that were not reversed. */
    private BigDecimal net(FinwatchUserPrincipal person, String type) {
        return jdbc.queryForObject("SELECT COALESCE(SUM(entry.amount), 0) FROM financial_transactions record "
                + "JOIN ledger_entries entry ON entry.transaction_id = record.id AND entry.side = 'DEBIT' "
                + "WHERE record.tenant_id = ? AND record.transaction_type = ? AND NOT EXISTS (SELECT 1 "
                + "FROM financial_transactions reversal WHERE reversal.reversal_of_transaction_id = record.id)",
                BigDecimal.class, tenant(person), type);
    }

    private MockHttpServletResponse send(FinwatchUserPrincipal person, MockHttpServletRequestBuilder request, String body,
            int status) throws Exception {
        request.with(user(person)).with(csrf());
        if (body != null) {
            request.contentType(APPLICATION_JSON).content(body);
        }
        MockHttpServletResponse response = mockMvc.perform(request).andReturn().getResponse();
        assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(status);
        return response;
    }

    private JsonNode json(MockHttpServletResponse response) throws Exception {
        return json.readTree(response.getContentAsByteArray());
    }

    private long count(String sql, Object... parameters) {
        Long value = jdbc.queryForObject(sql, Long.class, parameters);
        return value == null ? 0 : value;
    }

    private static byte[] tenant(FinwatchUserPrincipal person) {
        return bytes(person.tenantId());
    }

    private FinwatchUserPrincipal createUser(String name) {
        UUID tenantId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        String email = userId + "@finwatch.test";
        jdbc.update("INSERT INTO tenants (id, name, status, tenant_type) VALUES (?, ?, 'ACTIVE', 'PERSONAL')",
                bytes(tenantId), name);
        jdbc.update("INSERT INTO users (id, email, display_name, password_hash, status, country_code) "
                + "VALUES (?, ?, ?, 'x', 'ACTIVE', 'GH')", bytes(userId), email, name);
        jdbc.update("INSERT INTO tenant_memberships (id, tenant_id, user_id, role, status) "
                + "VALUES (?, ?, ?, 'OWNER', 'ACTIVE')", bytes(UUID.randomUUID()), bytes(tenantId), bytes(userId));
        return new FinwatchUserPrincipal(userId, tenantId, email, name, "x", "OWNER", 0, true);
    }
}
