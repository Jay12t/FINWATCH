package com.finwatch;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.finwatch.identity.application.EmailDelivery;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@AutoConfigureMockMvc
class IdentitySessionIsolationIntegrationTest {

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

    @MockBean
    private EmailDelivery emailDelivery;

    @Test
    void loggedInUsersReceiveOnlyTheirOwnIdentityAndPersonalTenant() throws Exception {
        Map<String, String> verificationTokens = new ConcurrentHashMap<>();
        doAnswer(invocation -> {
            verificationTokens.put(invocation.getArgument(0), invocation.getArgument(1));
            return null;
        }).when(emailDelivery).sendVerification(anyString(), anyString());

        String suffix = UUID.randomUUID().toString();
        String emailA = "person-a-" + suffix + "@example.test";
        String emailB = "person-b-" + suffix + "@example.test";
        registerAndVerify(emailA, "Person A", verificationTokens);
        registerAndVerify(emailB, "Person B", verificationTokens);

        MockHttpSession sessionA = login(emailA);
        MockHttpSession sessionB = login(emailB);
        assertThat(sessionA.getId()).isNotEqualTo(sessionB.getId());

        JsonNode userA = currentUser(sessionA);
        JsonNode userB = currentUser(sessionB);

        assertThat(userA.path("email").asText()).isEqualTo(emailA);
        assertThat(userB.path("email").asText()).isEqualTo(emailB);
        assertThat(userA.path("id").asText()).isNotEqualTo(userB.path("id").asText());
        assertThat(userA.path("tenantId").asText()).isNotEqualTo(userB.path("tenantId").asText());

        Integer membershipCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM tenant_memberships WHERE user_id = "
                        + "(SELECT id FROM users WHERE email = ?)",
                Integer.class,
                emailA);
        assertThat(membershipCount).isEqualTo(1);
    }

    @Test
    void unauthenticatedBusinessApiIsRejectedWithMysqlBackedApplication() throws Exception {
        mockMvc.perform(get("/api/v1/accounts"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void registrationMutationRequiresCsrfToken() throws Exception {
        mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(APPLICATION_JSON)
                        .content("{\"email\":\"csrf-check@example.test\","
                                + "\"displayName\":\"CSRF Check\","
                                + "\"password\":\"correct-horse-battery\"}"))
                .andExpect(status().isForbidden());
    }

    private void registerAndVerify(
            String email,
            String displayName,
            Map<String, String> verificationTokens) throws Exception {
        mockMvc.perform(post("/api/v1/auth/register")
                        .with(csrf())
                        .contentType(APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\","
                                + "\"displayName\":\"" + displayName + "\","
                                + "\"password\":\"correct-horse-battery\"}"))
                .andExpect(status().isAccepted());

        String token = verificationTokens.get(email);
        assertThat(token).isNotBlank();
        mockMvc.perform(post("/api/v1/auth/verify-email")
                        .with(csrf())
                        .contentType(APPLICATION_JSON)
                        .content("{\"token\":\"" + token + "\"}"))
                .andExpect(status().isNoContent());
    }

    private MockHttpSession login(String email) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/auth/login")
                        .with(csrf())
                        .contentType(APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\","
                                + "\"password\":\"correct-horse-battery\"}"))
                .andExpect(status().isOk())
                .andReturn();
        return (MockHttpSession) result.getRequest().getSession(false);
    }

    private JsonNode currentUser(MockHttpSession session) throws Exception {
        String response = mockMvc.perform(get("/api/v1/auth/me").session(session))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        return objectMapper.readTree(response);
    }
}
