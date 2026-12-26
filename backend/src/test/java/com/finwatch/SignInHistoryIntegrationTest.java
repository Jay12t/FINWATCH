package com.finwatch;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.finwatch.identity.application.EmailDelivery;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(properties = "finwatch.limits.emails-per-address=1000")
@AutoConfigureMockMvc
class SignInHistoryIntegrationTest {
    private static final String SIGN_INS = "/api/v1/auth/sign-ins";
    private static final String PASSWORD = "correct-horse-battery";

    private static final String CHROME = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Chrome/143.0.0.0 Safari/537.36";
    private static final String IPHONE = "Mozilla/5.0 (iPhone; CPU iPhone OS 18_7 like Mac OS X) "
            + "AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.1 Mobile/15E148 Safari/604.1";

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

    private final Map<String, String> sentCodes = new ConcurrentHashMap<>();
    private String email;
    private MockHttpSession session;
    /** Each test counts as another visitor, so the sign-in limits do not carry over. */
    private String address;
    private String browser = CHROME;

    @BeforeEach
    void signInWithAPassword() throws Exception {
        doAnswer(call -> sentCodes.put(call.getArgument(0), call.getArgument(1)))
                .when(emailDelivery).sendVerification(anyString(), anyString());
        doAnswer(call -> sentCodes.put(call.getArgument(0), call.getArgument(1)))
                .when(emailDelivery).sendPasswordReset(anyString(), anyString());
        address = "test-" + UUID.randomUUID();
        email = newPerson();
        session = passwordSession(email, PASSWORD);
    }

    @Test
    void eachSignInIsListedWithItsDeviceAndTheCurrentOneIsMarked() throws Exception {
        browser = IPHONE;
        MockHttpSession phone = passwordSession(email, PASSWORD);

        assertThat(lines(phone)).containsExactly(
                "SIGNED_IN Safari on iPhone 1 true", "SIGNED_IN Chrome on Windows 1 false");
        assertThat(lines(session)).containsExactly(
                "SIGNED_IN Safari on iPhone 1 false", "SIGNED_IN Chrome on Windows 1 true");
        // Nothing that could identify the person or their network is kept.
        assertThat(jdbcTemplate.queryForList("SELECT CAST(details AS CHAR) FROM identity_audit_events "
                + "WHERE user_id = (SELECT id FROM users WHERE email = ?) AND action = 'SIGNED_IN'",
                String.class, email))
                .containsExactlyInAnyOrder("{\"device\": \"Chrome on Windows\"}", "{\"device\": \"Safari on iPhone\"}");
    }

    @Test
    void wrongPasswordsAreAddedUpAndCannotHideRealSignIns() throws Exception {
        browser = IPHONE;
        for (int attempt = 0; attempt < 3; attempt++) {
            assertThat(login(email.toUpperCase(java.util.Locale.ROOT), "wrong-password-1")).isEqualTo(401);
        }
        addOld("SIGN_IN_FAILED", "Unknown device", 0, 200);

        assertThat(lines(session)).containsExactlyInAnyOrder(
                "SIGN_IN_FAILED Unknown device 200 false", "SIGN_IN_FAILED Safari on iPhone 3 false",
                "SIGNED_IN Chrome on Windows 1 true");
    }

    @Test
    void unknownPeopleLookTheSameAndLeaveNoRecord() throws Exception {
        Long before = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM identity_audit_events", Long.class);
        MockHttpServletResponse unknown = send(new MockHttpSession(), post("/api/v1/auth/login"),
                credentials("nobody-" + UUID.randomUUID() + "@example.test", PASSWORD));
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM identity_audit_events", Long.class))
                .isEqualTo(before);
        MockHttpServletResponse known = send(new MockHttpSession(), post("/api/v1/auth/login"),
                credentials(email, "wrong-password-1"));

        assertThat(unknown.getStatus()).isEqualTo(401).isEqualTo(known.getStatus());
        assertThat(unknown.getContentAsString()).isEqualTo(known.getContentAsString());
    }

    @Test
    void passwordAndPasskeyChangesAreListedAndTheSessionStaysMarked() throws Exception {
        SoftwarePasskey phone = new SoftwarePasskey();
        JsonNode options = body(send(session, post("/api/v1/auth/passkeys/options"), "{\"password\":\"" + PASSWORD + "\"}"));
        assertThat(send(session, post("/api/v1/auth/passkeys"), "{\"name\":\"Phone\",\"credential\":"
                + phone.create(options) + "}").getStatus()).isEqualTo(204);
        MockHttpSession byPasskey = new MockHttpSession();
        JsonNode challenge = body(send(byPasskey, post("/api/v1/auth/passkeys/sign-in/options"), null));
        assertThat(send(byPasskey, post("/api/v1/auth/passkeys/sign-in"), "{\"credential\":"
                + phone.sign(challenge) + "}").getStatus()).isEqualTo(200);
        assertThat(lines(byPasskey)).contains("SIGNED_IN_WITH_PASSKEY Chrome on Windows 1 true");

        assertThat(send(session, post("/api/v1/auth/password-change"), "{\"currentPassword\":\"" + PASSWORD
                + "\",\"newPassword\":\"another-horse-battery\"}").getStatus()).isEqualTo(204);
        String id = body(send(session, get("/api/v1/auth/passkeys"), null)).path(0).path("id").asText();
        assertThat(send(session, delete("/api/v1/auth/passkeys/" + id), null).getStatus()).isEqualTo(204);

        // Changing a password opens the session again, but that is not another sign-in.
        assertThat(lines(session)).containsExactly(
                "PASSKEY_REMOVED Chrome on Windows 1 false", "PASSWORD_CHANGED Chrome on Windows 1 false",
                "SIGNED_IN_WITH_PASSKEY Chrome on Windows 1 false", "PASSKEY_ADDED Chrome on Windows 1 false",
                "SIGNED_IN Chrome on Windows 1 true");
    }

    @Test
    void anEmailResetIsListed() throws Exception {
        MockHttpSession visitor = new MockHttpSession();
        assertThat(send(visitor, post("/api/v1/auth/password-recovery"), "{\"email\":\"" + email + "\"}")
                .getStatus()).isEqualTo(202);
        assertThat(send(visitor, post("/api/v1/auth/password-reset"), "{\"token\":\"" + sentCodes.get(email)
                + "\",\"newPassword\":\"recovered-horse-battery\"}").getStatus()).isEqualTo(204);

        assertThat(lines(passwordSession(email, "recovered-horse-battery"))).containsExactly(
                "SIGNED_IN Chrome on Windows 1 true", "PASSWORD_RESET Chrome on Windows 1 false",
                "SIGNED_IN Chrome on Windows 1 false");
    }

    @Test
    void peopleSeeOnlyTheirOwnHistoryAndMustBeSignedIn() throws Exception {
        MockHttpSession other = passwordSession(newPerson(), PASSWORD);
        assertThat(login(email, "wrong-password-1")).isEqualTo(401);

        assertThat(lines(other)).containsExactly("SIGNED_IN Chrome on Windows 1 true");
        assertThat(send(new MockHttpSession(), get(SIGN_INS), null).getStatus()).isEqualTo(401);
    }

    @Test
    void oldSignInsAreHiddenThenErasedButPasswordChangesStay() throws Exception {
        addOld("SIGNED_IN", "Old browser", 91, 1);
        addOld("SIGN_IN_FAILED", "Old browser", 91, 1);
        addOld("PASSWORD_CHANGED", "Old browser", 91, 1);
        addOld("SIGNED_IN", "Older browser", 89, 1);
        assertThat(lines(session)).containsExactly(
                "SIGNED_IN Chrome on Windows 1 true", "SIGNED_IN Older browser 1 false");

        passwordSession(email, PASSWORD);

        assertThat(jdbcTemplate.queryForList("SELECT action FROM identity_audit_events WHERE user_id = "
                + "(SELECT id FROM users WHERE email = ?) AND details ->> '$.device' = 'Old browser'",
                String.class, email)).containsExactly("PASSWORD_CHANGED");
    }

    /** Written as "action device count current", newest first. */
    private List<String> lines(MockHttpSession in) throws Exception {
        return body(send(in, get(SIGN_INS), null)).valueStream()
                .map(entry -> entry.path("action").asText() + " " + entry.path("device").asText() + " "
                        + entry.path("count").asInt() + " " + entry.path("current").asBoolean())
                .toList();
    }

    private void addOld(String action, String device, int daysAgo, int times) {
        for (int time = 0; time < times; time++) {
            jdbcTemplate.update("INSERT INTO identity_audit_events (id, tenant_id, user_id, action, details, created_at) "
                    + "SELECT UUID_TO_BIN(UUID()), m.tenant_id, u.id, ?, JSON_OBJECT('device', ?), "
                    + "CURRENT_TIMESTAMP(6) - INTERVAL ? DAY FROM users u "
                    + "JOIN tenant_memberships m ON m.user_id = u.id WHERE u.email = ?", action, device, daysAgo, email);
        }
    }

    private int login(String person, String password) throws Exception {
        return send(new MockHttpSession(), post("/api/v1/auth/login"), credentials(person, password)).getStatus();
    }

    private static String credentials(String person, String password) {
        return "{\"email\":\"" + person + "\",\"password\":\"" + password + "\"}";
    }

    private String newPerson() throws Exception {
        String person = "history-" + UUID.randomUUID() + "@example.test";
        assertThat(send(new MockHttpSession(), post("/api/v1/auth/register"), "{\"email\":\"" + person
                + "\",\"displayName\":\"History Person\",\"password\":\"" + PASSWORD
                + "\",\"dateOfBirth\":\"1990-01-01\",\"termsAccepted\":true,\"privacyAccepted\":true,"
                + "\"countryCode\":\"GH\"}").getStatus()).isEqualTo(202);
        assertThat(send(new MockHttpSession(), post("/api/v1/auth/verify-email"), "{\"email\":\"" + person
                + "\",\"code\":\"" + sentCodes.get(person) + "\"}").getStatus()).isEqualTo(204);
        return person;
    }

    private MockHttpSession passwordSession(String person, String password) throws Exception {
        MockHttpSession opened = new MockHttpSession();
        assertThat(send(opened, post("/api/v1/auth/login"), "{\"email\":\"" + person + "\",\"password\":\""
                + password + "\"}").getStatus()).isEqualTo(200);
        return opened;
    }

    private MockHttpServletResponse send(MockHttpSession in, MockHttpServletRequestBuilder request, String content)
            throws Exception {
        request.session(in).header("User-Agent", browser).with(csrf()).with(from -> {
            from.setRemoteAddr(address);
            return from;
        });
        if (content != null) {
            request.contentType(APPLICATION_JSON).content(content);
        }
        return mockMvc.perform(request).andReturn().getResponse();
    }

    private JsonNode body(MockHttpServletResponse response) throws Exception {
        assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(200);
        return objectMapper.readTree(response.getContentAsString());
    }
}
