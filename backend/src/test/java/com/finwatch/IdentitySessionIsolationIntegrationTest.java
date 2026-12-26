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
import org.springframework.mail.MailSendException;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.Map;
import java.time.LocalDate;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.ArgumentMatchers.eq;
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
        Map<String, String> verificationCodes = new ConcurrentHashMap<>();
        doAnswer(invocation -> {
            verificationCodes.put(invocation.getArgument(0), invocation.getArgument(1));
            return null;
        }).when(emailDelivery).sendVerification(anyString(), anyString());

        String suffix = UUID.randomUUID().toString();
        String emailA = "person-a-" + suffix + "@example.test";
        String emailB = "person-b-" + suffix + "@example.test";
        registerAndVerify(emailA, "Person A", verificationCodes);
        registerAndVerify(emailB, "Person B", verificationCodes);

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
                                + "\"password\":\"correct-horse-battery\","
                                + "\"dateOfBirth\":\"1990-01-01\","
                                + "\"termsAccepted\":true,\"privacyAccepted\":true,\"countryCode\":\"GH\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void registrationEmailFailureReturnsServerErrorAndRollsBackAccountCreation() throws Exception {
        String email = "mail-failure-" + UUID.randomUUID() + "@example.test";
        doThrow(new MailSendException("SMTP delivery failed"))
                .when(emailDelivery).sendVerification(eq(email), anyString());

        mockMvc.perform(post("/api/v1/auth/register")
                        .with(csrf())
                        .contentType(APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\","
                                + "\"displayName\":\"Mail Failure\","
                                + "\"password\":\"correct-horse-battery\","
                                + "\"dateOfBirth\":\"1990-01-01\","
                                + "\"termsAccepted\":true,\"privacyAccepted\":true,\"countryCode\":\"GH\"}"))
                .andExpect(status().is5xxServerError());

        Integer accountCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM users WHERE email = ?",
                Integer.class,
                email);
        assertThat(accountCount).isZero();
    }

    @Test
    void logoutInvalidatesTheAuthenticatedSession() throws Exception {
        Map<String, String> verificationCodes = new ConcurrentHashMap<>();
        doAnswer(invocation -> {
            verificationCodes.put(invocation.getArgument(0), invocation.getArgument(1));
            return null;
        }).when(emailDelivery).sendVerification(anyString(), anyString());

        String email = "logout-" + UUID.randomUUID() + "@example.test";
        registerAndVerify(email, "Logout Test", verificationCodes);
        MockHttpSession session = login(email);

        mockMvc.perform(post("/api/v1/auth/logout")
                        .session(session)
                        .with(csrf()))
                .andExpect(status().isNoContent());
        mockMvc.perform(get("/api/v1/auth/me").session(session))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void changingThePasswordKeepsThisSessionAndEndsTheOthers() throws Exception {
        Map<String, String> verificationCodes = new ConcurrentHashMap<>();
        doAnswer(invocation -> {
            verificationCodes.put(invocation.getArgument(0), invocation.getArgument(1));
            return null;
        }).when(emailDelivery).sendVerification(anyString(), anyString());
        String email = "change-" + UUID.randomUUID() + "@example.test";
        registerAndVerify(email, "Change Test", verificationCodes);
        MockHttpSession here = login(email);
        MockHttpSession elsewhere = login(email);

        assertThat(changePassword(here, "not-my-password-1", "a-brand-new-password")).isEqualTo(400);
        assertThat(changePassword(here, "correct-horse-battery", "short")).isEqualTo(400);
        assertThat(changePassword(here, "correct-horse-battery", "correct-horse-battery")).isEqualTo(400);
        assertThat(changePassword(here, "correct-horse-battery", "p".repeat(73))).isEqualTo(400);
        assertThat(currentUser(elsewhere).path("email").asText()).isEqualTo(email);

        assertThat(changePassword(here, "correct-horse-battery", "a-brand-new-password")).isEqualTo(204);

        assertThat(currentUser(here).path("email").asText()).isEqualTo(email);
        mockMvc.perform(get("/api/v1/auth/me").session(elsewhere)).andExpect(status().isUnauthorized());
        assertThat(signInStatus(email, "correct-horse-battery")).isEqualTo(401);
        assertThat(signInStatus(email, "a-brand-new-password")).isEqualTo(200);
    }

    @Test
    void passwordChangeNeedsASessionAndACsrfTokenAndLimitsGuesses() throws Exception {
        String body = "{\"currentPassword\":\"wrong-password-1\",\"newPassword\":\"a-brand-new-password\"}";
        mockMvc.perform(post("/api/v1/auth/password-change").with(csrf()).contentType(APPLICATION_JSON).content(body))
                .andExpect(status().isUnauthorized());

        Map<String, String> verificationCodes = new ConcurrentHashMap<>();
        doAnswer(invocation -> {
            verificationCodes.put(invocation.getArgument(0), invocation.getArgument(1));
            return null;
        }).when(emailDelivery).sendVerification(anyString(), anyString());
        String email = "guess-" + UUID.randomUUID() + "@example.test";
        registerAndVerify(email, "Guess Test", verificationCodes);
        MockHttpSession session = login(email);
        mockMvc.perform(post("/api/v1/auth/password-change").session(session)
                        .contentType(APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden());
        for (int attempt = 0; attempt < 5; attempt++) {
            assertThat(changePassword(session, "wrong-password-1", "a-brand-new-password")).isEqualTo(400);
        }
        assertThat(changePassword(session, "correct-horse-battery", "a-brand-new-password")).isEqualTo(429);
    }

    private int changePassword(MockHttpSession session, String current, String next) throws Exception {
        return mockMvc.perform(post("/api/v1/auth/password-change")
                        .session(session)
                        .with(csrf())
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                Map.of("currentPassword", current, "newPassword", next))))
                .andReturn().getResponse().getStatus();
    }

    private int signInStatus(String email, String password) throws Exception {
        return mockMvc.perform(post("/api/v1/auth/login")
                        .with(csrf())
                        .contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("email", email, "password", password))))
                .andReturn().getResponse().getStatus();
    }

    private void registerAndVerify(
            String email,
            String displayName,
            Map<String, String> verificationCodes) throws Exception {
        mockMvc.perform(post("/api/v1/auth/register")
                        .with(csrf())
                        .contentType(APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\","
                                + "\"displayName\":\"" + displayName + "\","
                                + "\"password\":\"correct-horse-battery\","
                                + "\"dateOfBirth\":\"1990-01-01\","
                                + "\"termsAccepted\":true,\"privacyAccepted\":true,\"countryCode\":\"GH\"}"))
                .andExpect(status().isAccepted());

        String code = verificationCodes.get(email);
        assertThat(code).matches("\\d{6}");
        mockMvc.perform(post("/api/v1/auth/verify-email")
                        .with(csrf())
                        .contentType(APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"code\":\"" + code + "\"}"))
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
