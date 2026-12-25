package com.finwatch;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.finwatch.activity.application.ActivityService;
import com.finwatch.identity.application.FinwatchUserPrincipal;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.UUID;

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
class ActivityIntegrationTest {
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
    private ActivityService service;

    @Test
    void countsRealActivityOfEveryoneAndRevealsNothingElse() throws Exception {
        JsonNode before = recount();
        assertThat(before.path("records")).hasSize(7).allMatch(day -> day.path("count").asInt() == 0);

        FinwatchUserPrincipal first = createUser("First Secret Person", "ACTIVE");
        FinwatchUserPrincipal second = createUser("Second Secret Person", "ACTIVE");
        createUser("Unverified Person", "PENDING_VERIFICATION");
        String bank = createAccount(first, "Hidden Bank", "7654321");
        String removed = createAccount(second, "Gone", "10");
        createAccount(second, "Wallet", "20");
        for (String amount : new String[] {"11", "12"}) {
            send(first, "/api/v1/transactions", "{\"type\":\"EXPENSE\",\"accountId\":\"" + bank + "\",\"amount\":" + amount
                    + ",\"currency\":\"GHS\",\"description\":\"Hidden purchase\",\"occurredOn\":\"2020-01-01\"}");
        }
        send(first, "/api/v1/savings-goals", "{\"name\":\"Hidden goal\",\"targetAmount\":900,\"currency\":\"GHS\","
                + "\"targetDate\":\"" + LocalDate.now().plusYears(1) + "\",\"fundingAccountId\":\"" + bank + "\"}");
        mockMvc.perform(delete("/api/v1/accounts/" + removed).with(user(second)).with(csrf()));

        JsonNode activity = recount();
        assertThat(activity.path("people").asInt()).isEqualTo(before.path("people").asInt() + 2);
        assertThat(activity.path("accounts").asInt()).isEqualTo(2);
        assertThat(activity.path("savingsGoals").asInt()).isEqualTo(1);
        // Three opening balances and two expenses, counted on the day they were added, not their own date.
        assertThat(activity.path("records").get(6).path("count").asInt()).isEqualTo(5);
        assertThat(activity.path("records").get(6).path("date").asText())
                .isEqualTo(LocalDate.now(ZoneOffset.UTC).toString());
        assertThat(activity.path("records").get(0).path("date").asText())
                .isEqualTo(LocalDate.now(ZoneOffset.UTC).minusDays(6).toString());

        assertThat(activity.fieldNames()).toIterable()
                .containsExactlyInAnyOrder("people", "accounts", "savingsGoals", "records");
        assertThat(activity.toString()).doesNotContain("Secret", "Hidden", "7654321", "GHS",
                first.userId().toString(), first.tenantId().toString());
    }

    @Test
    void visitorsCannotMakeTheDatabaseRecountEveryTime() throws Exception {
        assertThat(ReflectionTestUtils.getField(service, "keepFor")).isEqualTo(Duration.ofMinutes(5));
        JsonNode before = recount();
        createUser("Newcomer", "ACTIVE");

        assertThat(read()).isEqualTo(before);
        assertThat(recount().path("people").asInt()).isEqualTo(before.path("people").asInt() + 1);
    }

    private JsonNode recount() throws Exception {
        ReflectionTestUtils.setField(service, "expiresAt", Instant.MIN);
        return read();
    }

    /** Reads as a visitor who is not signed in. */
    private JsonNode read() throws Exception {
        var response = mockMvc.perform(get("/api/v1/activity")).andReturn().getResponse();
        assertThat(response.getStatus()).isEqualTo(200);
        return objectMapper.readTree(response.getContentAsString());
    }

    private String createAccount(FinwatchUserPrincipal principal, String name, String balance) throws Exception {
        return send(principal, "/api/v1/accounts", "{\"name\":\"" + name + "\",\"type\":\"BANK\",\"currency\":\"GHS\","
                + "\"currentBalance\":" + balance + ",\"includeInTracking\":true}").path("id").asText();
    }

    private JsonNode send(FinwatchUserPrincipal principal, String path, String body) throws Exception {
        var response = mockMvc.perform(post(path).with(user(principal)).with(csrf())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(APPLICATION_JSON).content(body)).andReturn().getResponse();
        assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(201);
        return objectMapper.readTree(response.getContentAsString());
    }

    private FinwatchUserPrincipal createUser(String name, String status) {
        UUID tenantId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        String email = userId + "@example.test";
        jdbcTemplate.update("INSERT INTO tenants (id, name, status, tenant_type) VALUES (?, ?, 'ACTIVE', 'PERSONAL')",
                bytes(tenantId), name);
        jdbcTemplate.update("INSERT INTO users (id, email, display_name, password_hash, status) "
                + "VALUES (?, ?, ?, 'test-hash', ?)", bytes(userId), email, name, status);
        jdbcTemplate.update("INSERT INTO tenant_memberships (id, tenant_id, user_id, role, status) "
                + "VALUES (?, ?, ?, 'OWNER', 'ACTIVE')", bytes(UUID.randomUUID()), bytes(tenantId), bytes(userId));
        return new FinwatchUserPrincipal(userId, tenantId, email, name, "test-hash", "OWNER", 0, true);
    }
}
