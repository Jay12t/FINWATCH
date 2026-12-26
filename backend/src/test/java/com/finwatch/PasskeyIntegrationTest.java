package com.finwatch;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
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
class PasskeyIntegrationTest {
    private static final String PASSKEYS = "/api/v1/auth/passkeys";
    private static final String PASSWORD = "correct-horse-battery";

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
    void aRegisteredPasskeyOpensThePersonsOwnWorkspaceAndThePasswordStillWorks() throws Exception {
        SoftwarePasskey phone = register(session, "  My iPhone ");
        JsonNode listed = body(send(session, get(PASSKEYS), null)).path(0);
        assertThat(listed.path("name").asText()).isEqualTo("My iPhone");
        assertThat(listed.path("lastUsedAt").isNull()).isTrue();
        assertThat(listed.has("publicKey") || listed.has("credentialId")).isFalse();

        MockHttpSession fresh = new MockHttpSession();
        String idBefore = fresh.getId();
        MockHttpServletResponse signedIn = signIn(fresh, phone);
        assertThat(signedIn.getStatus()).isEqualTo(200);
        assertThat(fresh.getId()).isNotEqualTo(idBefore);
        JsonNode byPassword = body(send(session, get("/api/v1/auth/me"), null));
        assertThat(body(signedIn)).isEqualTo(byPassword);
        assertThat(body(send(fresh, get("/api/v1/auth/me"), null))).isEqualTo(byPassword);
        assertThat(send(fresh, get("/api/v1/accounts"), null).getStatus()).isEqualTo(200);

        assertThat(body(send(session, get(PASSKEYS), null)).path(0).path("lastUsedAt").isNull()).isFalse();
        assertThat(signIn(new MockHttpSession(), phone).getStatus()).isEqualTo(200);
        passwordSession(email, PASSWORD);
    }

    @Test
    void theDeviceMustAlwaysCheckThePersonAndNoAccountIsNamed() throws Exception {
        JsonNode creation = beginRegistration(session);
        assertThat(creation.path("authenticatorSelection").path("userVerification").asText()).isEqualTo("required");
        assertThat(creation.path("authenticatorSelection").path("residentKey").asText()).isEqualTo("required");
        assertThat(creation.path("authenticatorSelection").path("authenticatorAttachment").isMissingNode()
                || creation.path("authenticatorSelection").path("authenticatorAttachment").isNull()).isTrue();
        register(session, "Phone");
        JsonNode request = beginSignIn(new MockHttpSession());
        assertThat(request.path("userVerification").asText()).isEqualTo("required");
        assertThat(request.path("rpId").asText()).isEqualTo("localhost");
        assertThat(request.path("allowCredentials")).isEmpty();
        assertThat(request.path("challenge").asText()).hasSizeGreaterThanOrEqualTo(43)
                .isNotEqualTo(beginSignIn(new MockHttpSession()).path("challenge").asText());
    }

    @Test
    void aChallengeWorksOnceAndOnlyInItsOwnBrowser() throws Exception {
        SoftwarePasskey phone = register(session, "Phone");
        MockHttpSession browser = new MockHttpSession();
        String answer = wrap(phone.sign(beginSignIn(browser)));
        assertThat(send(new MockHttpSession(), post(PASSKEYS + "/sign-in"), answer).getStatus()).isEqualTo(401);
        assertThat(send(browser, post(PASSKEYS + "/sign-in"), answer).getStatus()).isEqualTo(200);
        assertThat(send(browser, post(PASSKEYS + "/sign-in"), answer).getStatus()).isEqualTo(401);

        // A failed answer uses the challenge up too.
        MockHttpSession other = new MockHttpSession();
        JsonNode options = beginSignIn(other);
        assertThat(send(other, post(PASSKEYS + "/sign-in"), "{\"credential\":{}}").getStatus()).isEqualTo(401);
        assertThat(send(other, post(PASSKEYS + "/sign-in"), wrap(phone.sign(options))).getStatus()).isEqualTo(401);

        // An answer to an older challenge is not accepted for a newer one.
        MockHttpSession twice = new MockHttpSession();
        String older = wrap(phone.sign(beginSignIn(twice)));
        beginSignIn(twice);
        assertThat(send(twice, post(PASSKEYS + "/sign-in"), older).getStatus()).isEqualTo(401);
    }

    @Test
    void aRegistrationChallengeAlsoWorksOnce() throws Exception {
        SoftwarePasskey phone = new SoftwarePasskey();
        String created = named("Phone", phone.create(beginRegistration(session)));
        assertThat(send(session, post(PASSKEYS), created).getStatus()).isEqualTo(204);
        assertThat(send(session, post(PASSKEYS), created).getStatus()).isEqualTo(400);

        // The same device key cannot be added again, not even by someone else.
        MockHttpSession other = passwordSession(newPerson(), PASSWORD);
        assertThat(send(other, post(PASSKEYS), named("Phone", phone.create(beginRegistration(other)))).getStatus())
                .isEqualTo(400);
        assertThat(body(send(other, get(PASSKEYS), null))).isEmpty();
    }

    @Test
    void wrongSitesUnverifiedPeopleAndForgedAnswersAreRefused() throws Exception {
        SoftwarePasskey phone = register(session, "Phone");
        phone.origin = "https://finwatch.example.test";
        assertThat(signIn(new MockHttpSession(), phone).getStatus()).isEqualTo(401);
        phone.origin = "http://localhost:5173";
        phone.domain = "example.test";
        assertThat(signIn(new MockHttpSession(), phone).getStatus()).isEqualTo(401);
        phone.domain = "localhost";
        phone.personVerified = false;
        assertThat(signIn(new MockHttpSession(), phone).getStatus()).isEqualTo(401);
        phone.personVerified = true;

        MockHttpSession browser = new MockHttpSession();
        ObjectNode forged = phone.sign(beginSignIn(browser));
        JsonNode otherSignature = new SoftwarePasskeyWithHandle(phone).sign(beginSignIn(new MockHttpSession()))
                .path("response").path("signature");
        ((ObjectNode) forged.path("response")).set("signature", otherSignature);
        assertThat(send(browser, post(PASSKEYS + "/sign-in"), wrap(forged)).getStatus()).isEqualTo(401);

        // Naming another person does not change whose passkey it is.
        byte[] own = phone.userHandle;
        phone.userHandle = UUID.randomUUID().toString().substring(0, 16).getBytes();
        assertThat(signIn(new MockHttpSession(), phone).getStatus()).isEqualTo(401);
        phone.userHandle = own;

        assertThat(signIn(new MockHttpSession(), phone).getStatus()).isEqualTo(200);
        // A counter that goes backwards is the sign of a copied key.
        phone.counter = 0;
        assertThat(signIn(new MockHttpSession(), phone).getStatus()).isEqualTo(401);

        SoftwarePasskey unverified = new SoftwarePasskey();
        unverified.personVerified = false;
        assertThat(send(session, post(PASSKEYS), named("X", unverified.create(beginRegistration(session))))
                .getStatus()).isEqualTo(400);
        SoftwarePasskey elsewhere = new SoftwarePasskey();
        elsewhere.origin = "https://finwatch.example.test";
        assertThat(send(session, post(PASSKEYS), named("X", elsewhere.create(beginRegistration(session))))
                .getStatus()).isEqualTo(400);
        assertThat(body(send(session, get(PASSKEYS), null))).hasSize(1);
    }

    @Test
    void addingAPasskeyNeedsASessionTheCurrentPasswordAndACsrfToken() throws Exception {
        String password = "{\"password\":\"" + PASSWORD + "\"}";
        assertThat(send(new MockHttpSession(), post(PASSKEYS + "/options"), password).getStatus()).isEqualTo(401);
        assertThat(send(new MockHttpSession(), get(PASSKEYS), null).getStatus()).isEqualTo(401);
        assertThat(mockMvc.perform(post(PASSKEYS + "/options").session(session).contentType(APPLICATION_JSON)
                .content(password)).andReturn().getResponse().getStatus()).isEqualTo(403);
        assertThat(mockMvc.perform(post(PASSKEYS + "/sign-in/options"))
                .andReturn().getResponse().getStatus()).isEqualTo(403);
        for (int attempt = 0; attempt < 5; attempt++) {
            assertThat(send(session, post(PASSKEYS + "/options"), "{\"password\":\"wrong-password-1\"}")
                    .getStatus()).isEqualTo(400);
        }
        assertThat(send(session, post(PASSKEYS + "/options"), password).getStatus()).isEqualTo(429);
    }

    @Test
    void aPersonCanHaveSeveralDevicesUpToTheLimit() throws Exception {
        SoftwarePasskey laptop = register(session, "Laptop");
        SoftwarePasskey phone = register(session, "Phone");
        assertThat(beginRegistration(session).path("excludeCredentials")).hasSize(2);
        assertThat(signIn(new MockHttpSession(), laptop).getStatus()).isEqualTo(200);
        assertThat(signIn(new MockHttpSession(), phone).getStatus()).isEqualTo(200);
        for (int number = 3; number <= 10; number++) {
            register(session, "Device " + number);
        }
        assertThat(send(session, post(PASSKEYS + "/options"), "{\"password\":\"" + PASSWORD + "\"}")
                .getStatus()).isEqualTo(409);
    }

    @Test
    void removingAPasskeyStopsItAndEndsTheOtherSessions() throws Exception {
        SoftwarePasskey lost = register(session, "Lost phone");
        SoftwarePasskey kept = register(session, "Laptop");
        MockHttpSession onLostPhone = new MockHttpSession();
        assertThat(signIn(onLostPhone, lost).getStatus()).isEqualTo(200);
        String id = body(send(session, get(PASSKEYS), null)).path(0).path("id").asText();

        assertThat(send(session, delete(PASSKEYS + "/" + id), null).getStatus()).isEqualTo(204);
        assertThat(send(onLostPhone, get("/api/v1/auth/me"), null).getStatus()).isEqualTo(401);
        assertThat(signIn(new MockHttpSession(), lost).getStatus()).isEqualTo(401);
        assertThat(send(session, get("/api/v1/auth/me"), null).getStatus()).isEqualTo(200);
        assertThat(signIn(new MockHttpSession(), kept).getStatus()).isEqualTo(200);
        assertThat(jdbcTemplate.queryForList("SELECT action FROM identity_audit_events WHERE user_id = "
                + "(SELECT id FROM users WHERE email = ?) AND action LIKE 'PASSKEY%'", String.class, email))
                .containsExactlyInAnyOrder("PASSKEY_ADDED", "PASSKEY_ADDED", "PASSKEY_REMOVED");
    }

    @Test
    void onePersonCannotSeeRemoveOrUseAnothersPasskeys() throws Exception {
        SoftwarePasskey mine = register(session, "Mine");
        String id = body(send(session, get(PASSKEYS), null)).path(0).path("id").asText();
        MockHttpSession other = passwordSession(newPerson(), PASSWORD);
        assertThat(body(send(other, get(PASSKEYS), null))).isEmpty();
        assertThat(send(other, delete(PASSKEYS + "/" + id), null).getStatus()).isEqualTo(404);
        assertThat(send(other, get("/api/v1/auth/me"), null).getStatus()).isEqualTo(200);

        // Signing in over someone else's session switches completely to the passkey's own workspace.
        JsonNode me = body(send(session, get("/api/v1/auth/me"), null));
        assertThat(body(signIn(other, mine)).path("tenantId")).isEqualTo(me.path("tenantId"));
        assertThat(body(send(other, get("/api/v1/auth/me"), null))).isEqualTo(me);
    }

    @Test
    void aClosedAccountCannotUseItsPasskey() throws Exception {
        SoftwarePasskey phone = register(session, "Phone");
        jdbcTemplate.update("UPDATE users SET status = 'PENDING_VERIFICATION' WHERE email = ?", email);
        int byPassword = send(new MockHttpSession(), post("/api/v1/auth/login"), "{\"email\":\"" + email
                + "\",\"password\":\"" + PASSWORD + "\"}").getStatus();
        assertThat(byPassword).isEqualTo(401);
        assertThat(signIn(new MockHttpSession(), phone).getStatus()).isEqualTo(401);
    }

    @Test
    void anEmailResetRemovesEveryPasskeyButAPasswordChangeKeepsThem() throws Exception {
        SoftwarePasskey phone = register(session, "Phone");
        assertThat(send(session, post("/api/v1/auth/password-change"), "{\"currentPassword\":\"" + PASSWORD
                + "\",\"newPassword\":\"another-horse-battery\"}").getStatus()).isEqualTo(204);
        assertThat(signIn(new MockHttpSession(), phone).getStatus()).isEqualTo(200);

        MockHttpSession visitor = new MockHttpSession();
        assertThat(send(visitor, post("/api/v1/auth/password-recovery"), "{\"email\":\"" + email + "\"}")
                .getStatus()).isEqualTo(202);
        assertThat(send(visitor, post("/api/v1/auth/password-reset"), "{\"token\":\"" + sentCodes.get(email)
                + "\",\"newPassword\":\"recovered-horse-battery\"}").getStatus()).isEqualTo(204);
        assertThat(signIn(new MockHttpSession(), phone).getStatus()).isEqualTo(401);
        assertThat(send(session, get("/api/v1/auth/me"), null).getStatus()).isEqualTo(401);
        assertThat(body(send(passwordSession(email, "recovered-horse-battery"), get(PASSKEYS), null))).isEmpty();
    }

    @Test
    void passkeyAttemptsAreLimitedWithoutBlockingPasswords() throws Exception {
        for (int attempt = 0; attempt < 50; attempt++) {
            beginSignIn(new MockHttpSession());
        }
        assertThat(send(new MockHttpSession(), post(PASSKEYS + "/sign-in/options"), null).getStatus()).isEqualTo(429);
        passwordSession(email, PASSWORD);
    }

    private SoftwarePasskey register(MockHttpSession owner, String name) throws Exception {
        SoftwarePasskey device = new SoftwarePasskey();
        MockHttpServletResponse response =
                send(owner, post(PASSKEYS), named(name, device.create(beginRegistration(owner))));
        assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(204);
        return device;
    }

    private JsonNode beginRegistration(MockHttpSession owner) throws Exception {
        return body(send(owner, post(PASSKEYS + "/options"), "{\"password\":\"" + PASSWORD + "\"}"));
    }

    private JsonNode beginSignIn(MockHttpSession browser) throws Exception {
        return body(send(browser, post(PASSKEYS + "/sign-in/options"), null));
    }

    private MockHttpServletResponse signIn(MockHttpSession browser, SoftwarePasskey device) throws Exception {
        return send(browser, post(PASSKEYS + "/sign-in"), wrap(device.sign(beginSignIn(browser))));
    }

    private static String wrap(JsonNode credential) {
        return "{\"credential\":" + credential + "}";
    }

    private static String named(String name, JsonNode credential) {
        return "{\"name\":\"" + name + "\",\"credential\":" + credential + "}";
    }

    private String newPerson() throws Exception {
        String person = "passkey-" + UUID.randomUUID() + "@example.test";
        assertThat(send(new MockHttpSession(), post("/api/v1/auth/register"), "{\"email\":\"" + person
                + "\",\"displayName\":\"Passkey Person\",\"password\":\"" + PASSWORD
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
        request.session(in).with(csrf()).with(from -> {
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

    /** Someone else's key, claiming the same person and passkey. */
    private static final class SoftwarePasskeyWithHandle extends SoftwarePasskey {
        private SoftwarePasskeyWithHandle(SoftwarePasskey copied) throws Exception {
            userHandle = copied.userHandle;
        }
    }
}
