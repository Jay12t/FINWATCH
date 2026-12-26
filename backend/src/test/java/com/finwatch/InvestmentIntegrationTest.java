package com.finwatch;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.finwatch.feeds.PublicFeed;
import com.finwatch.identity.application.FinwatchUserPrincipal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static com.finwatch.identity.infrastructure.JdbcIdentityRepository.bytes;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@AutoConfigureMockMvc
class InvestmentIntegrationTest {
    private static final String INVESTMENTS = "/api/v1/investments";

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
    static class FixedPrices {
        @Bean
        @Primary
        PublicFeed fixedFeed() {
            return address -> (address.contains("gse") ? "[{\"name\":\"MTNGH\",\"price\":6.3,\"change\":0.3}]"
                    : address.contains("markets") ? "[{\"id\":\"bitcoin\",\"symbol\":\"btc\",\"name\":\"Bitcoin\","
                    + "\"current_price\":50000,\"price_change_percentage_24h\":-20,"
                    + "\"last_updated\":\"2026-12-26T03:00:00.000Z\"}]"
                    : "{\"bitcoin\":{\"usd\":50000,\"ghs\":600000}}").getBytes(StandardCharsets.UTF_8);
        }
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

    @Test
    void valuesHoldingsAtTheLatestPrices() throws Exception {
        json(send(owner, post(INVESTMENTS), body("CRYPTO", "bitcoin", "0.01", "5000", "GHS")), 201);
        JsonNode portfolio = json(send(owner, post(INVESTMENTS), body("GHANA_SHARE", "MTNGH", "100", "null", "GHS")), 201);

        JsonNode bitcoin = portfolio.path("holdings").get(0);
        assertThat(bitcoin.path("value").asText()).isEqualTo("6000");
        assertThat(bitcoin.path("dayChange").asText()).isEqualTo("-1500");
        assertThat(bitcoin.path("changePercent").asText()).isEqualTo("-20");
        assertThat(bitcoin.path("gain").asText()).isEqualTo("1000");
        assertThat(bitcoin.path("gainPercent").asText()).isEqualTo("20");
        assertThat(bitcoin.path("asOf").asText()).startsWith("2026-12-26T03:00:00");
        JsonNode share = portfolio.path("holdings").get(1);
        assertThat(share.path("value").asText()).isEqualTo("630");
        assertThat(share.path("changePercent").asText()).isEqualTo("5");
        assertThat(share.path("dayChange").asText()).isEqualTo("30");
        assertThat(share.path("gain").isNull()).isTrue();
        assertThat(portfolio.path("totals")).hasSize(1);
        JsonNode total = portfolio.path("totals").get(0);
        assertThat(total.path("value").asText()).isEqualTo("6630");
        assertThat(total.path("dayChange").asText()).isEqualTo("-1470");
        assertThat(total.path("gain").asText()).isEqualTo("1000");
    }

    @Test
    void showsAHoldingWithoutAPriceInsteadOfGuessingOne() throws Exception {
        jdbcTemplate.update("INSERT INTO investment_holdings (id, tenant_id, kind, symbol, code, name, quantity, currency) "
                + "VALUES (?, ?, 'GHANA_SHARE', 'GONE', 'GONE', 'GONE', 5, 'GHS')",
                bytes(UUID.randomUUID()), bytes(owner.tenantId()));

        JsonNode portfolio = json(send(owner, get(INVESTMENTS), null), 200);

        assertThat(portfolio.path("holdings").get(0).path("value").isNull()).isTrue();
        assertThat(portfolio.path("totals").get(0).path("withoutPrice").asInt()).isEqualTo(1);
    }

    @Test
    void refusesInvalidAndRepeatedEntries() throws Exception {
        assertThat(send(owner, post(INVESTMENTS), body("CRYPTO", "made-up", "1", "1", "USD")).getStatus()).isEqualTo(400);
        assertThat(send(owner, post(INVESTMENTS), body("CRYPTO", "bitcoin", "0", "1", "USD")).getStatus()).isEqualTo(400);
        assertThat(send(owner, post(INVESTMENTS), body("CRYPTO", "bitcoin", "1", "-1", "USD")).getStatus()).isEqualTo(400);
        assertThat(send(owner, post(INVESTMENTS), body("GHANA_SHARE", "MTNGH", "1", "1", "USD")).getStatus()).isEqualTo(400);
        assertThat(send(owner, post(INVESTMENTS), body("CRYPTO", "bitcoin", "1", "1", "USD")).getStatus()).isEqualTo(201);
        assertThat(send(owner, post(INVESTMENTS), body("CRYPTO", "bitcoin", "1", "1", "USD")).getStatus()).isEqualTo(409);
        assertThat(json(send(owner, get(INVESTMENTS), null), 200).path("holdings")).hasSize(1);
        assertThat(mockMvc.perform(get(INVESTMENTS)).andReturn().getResponse().getStatus()).isEqualTo(401);
        assertThat(mockMvc.perform(post(INVESTMENTS).with(user(owner)).contentType(APPLICATION_JSON)
                .content(body("CRYPTO", "bitcoin", "1", "1", "USD"))).andReturn().getResponse().getStatus()).isEqualTo(403);
    }

    @Test
    void onlyTheOwnerCanSeeChangeOrRemoveAHolding() throws Exception {
        String id = json(send(owner, post(INVESTMENTS), body("CRYPTO", "bitcoin", "1", "1", "USD")), 201)
                .path("holdings").get(0).path("id").asText();
        String change = "{\"quantity\":2.5,\"amountPaid\":null}";

        assertThat(json(send(other, get(INVESTMENTS), null), 200).path("holdings")).isEmpty();
        assertThat(send(other, put(INVESTMENTS + "/" + id), change).getStatus()).isEqualTo(404);
        assertThat(send(other, delete(INVESTMENTS + "/" + id), null).getStatus()).isEqualTo(404);

        JsonNode changed = json(send(owner, put(INVESTMENTS + "/" + id), change), 200).path("holdings").get(0);
        assertThat(changed.path("quantity").asText()).isEqualTo("2.5");
        assertThat(changed.path("value").asText()).isEqualTo("125000");
        assertThat(changed.path("amountPaid").isNull()).isTrue();
        assertThat(json(send(owner, delete(INVESTMENTS + "/" + id), null), 200).path("holdings")).isEmpty();
    }

    @Test
    void listsWhatCanBeTracked() throws Exception {
        JsonNode coins = json(send(owner, get(INVESTMENTS + "/instruments?kind=CRYPTO"), null), 200);
        assertThat(coins.get(0).path("code").asText()).isEqualTo("BTC");
        assertThat(coins.get(0).path("currencies")).hasSize(2);
        assertThat(send(owner, get(INVESTMENTS + "/instruments?kind=GOLD"), null).getStatus()).isEqualTo(400);
    }

    private static String body(String kind, String symbol, String quantity, String paid, String currency) {
        return "{\"kind\":\"" + kind + "\",\"symbol\":\"" + symbol + "\",\"quantity\":" + quantity
                + ",\"amountPaid\":" + paid + ",\"currency\":\"" + currency + "\"}";
    }

    private JsonNode json(MockHttpServletResponse response, int status) throws Exception {
        assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(status);
        return objectMapper.readTree(response.getContentAsString());
    }

    private MockHttpServletResponse send(
            FinwatchUserPrincipal principal, MockHttpServletRequestBuilder request, String body) throws Exception {
        if (body != null) {
            request.contentType(APPLICATION_JSON).content(body);
        }
        return mockMvc.perform(request.with(user(principal)).with(csrf())).andReturn().getResponse();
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
