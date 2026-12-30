package com.finwatch;

import com.finwatch.account.application.FinancialAccountRepository;
import com.finwatch.account.application.FinancialAccountLedgerProvisioner;
import com.finwatch.identity.infrastructure.JdbcIdentityRepository;
import com.finwatch.ledger.application.TransactionCategoryRepository;
import com.finwatch.ledger.application.TransactionRepository;
import com.finwatch.identity.application.FinwatchUserPrincipal;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.http.MediaType;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Optional;
import java.util.UUID;

@SpringBootTest(
        properties = {
                "spring.autoconfigure.exclude="
                        + "org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration,"
                        + "org.springframework.boot.autoconfigure.orm.jpa.HibernateJpaAutoConfiguration,"
                        + "org.springframework.boot.autoconfigure.flyway.FlywayAutoConfiguration"
        })
@AutoConfigureMockMvc
class FoundationSecurityIntegrationTest {

    @MockBean
    private JdbcIdentityRepository identityRepository;

    @MockBean
    private FinancialAccountRepository financialAccountRepository;

    @MockBean
    private FinancialAccountLedgerProvisioner financialAccountLedgerProvisioner;

    @MockBean
    private TransactionRepository transactionRepository;

    @MockBean
    private com.finwatch.ledger.application.StatementImportRepository statementImportRepository;

    @MockBean
    private TransactionCategoryRepository transactionCategoryRepository;

    @MockBean
    private com.finwatch.savings.application.SavingsGoalRepository savingsGoalRepository;

    @MockBean
    private com.finwatch.dashboard.application.DashboardRepository dashboardRepository;

    @MockBean
    private com.finwatch.analytics.application.AnalyticsRepository analyticsRepository;

    @MockBean
    private com.finwatch.identity.infrastructure.JdbcAccountEraser accountEraser;

    @MockBean
    private com.finwatch.activity.application.ActivityRepository activityRepository;

    @MockBean
    private com.finwatch.country.application.CountryRepository countryRepository;

    @MockBean
    private com.finwatch.investment.application.HoldingRepository holdingRepository;

    @MockBean
    private com.finwatch.identity.infrastructure.JdbcPasskeyRepository passkeyRepository;

    @MockBean
    private com.finwatch.identity.infrastructure.JdbcSignInRepository signInRepository;

    @MockBean
    private com.finwatch.consent.application.ConsentRepository consentRepository;

    @MockBean
    private com.finwatch.connection.infrastructure.JdbcConnectionRepository connectionRepository;

    @MockBean
    private com.finwatch.connection.infrastructure.JdbcExternalLineRepository externalLineRepository;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void healthEndpointIsPublic() throws Exception {
        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk());
    }

    @Test
    void businessApiRequiresAnAuthenticatedSession() throws Exception {
        mockMvc.perform(get("/api/v1/accounts"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/reports?period=MONTH"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void anyoneMayAskWhetherAnInvitationIsNeeded() throws Exception {
        String answer = mockMvc.perform(get("/api/v1/auth/registration"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(answer).isEqualTo("{\"invitationRequired\":false}");
    }

    @Test
    void csrfBootstrapIsPublic() throws Exception {
        var result = mockMvc.perform(get("/api/v1/auth/csrf"))
                .andExpect(status().isOk());
        JsonNode response = objectMapper.readTree(result.andReturn().getResponse().getContentAsString());
        assertThat(response.path("headerName").asText()).isEqualTo("X-XSRF-TOKEN");
        assertThat(response.path("token").asText()).isNotBlank();
        assertThat(result.andReturn().getResponse().getCookie("XSRF-TOKEN")).isNotNull();
        assertThat(result.andReturn().getResponse().getCookie("JSESSIONID")).isNull();
    }

    @Test
    void corsAllowsBothLocalBrowserOriginsWithCredentials() throws Exception {
        for (String origin : new String[] {
                "http://localhost:5173",
                "http://127.0.0.1:5173"
        }) {
            mockMvc.perform(options("/api/v1/auth/register")
                            .header("Origin", origin)
                            .header("Access-Control-Request-Method", "POST")
                            .header("Access-Control-Request-Headers", "content-type,x-xsrf-token,idempotency-key"))
                    .andExpect(status().isOk())
                    .andExpect(header().string("Access-Control-Allow-Origin", origin))
                    .andExpect(header().string("Access-Control-Allow-Credentials", "true"));
        }
    }

    @Test
    void registrationRequiresAPasswordOfAtLeastEightCharacters() throws Exception {
        assertThat(registrationStatus("seven-7")).isEqualTo(400);
        // Eight characters pass validation and reach email delivery, which is disabled in this test.
        assertThat(registrationStatus("eight-88")).isEqualTo(503);
        assertThat(registrationStatus("password")).isEqualTo(400);
    }

    @Test
    void wrongPasswordsAreLimitedForEachPersonAndAddress() throws Exception {
        for (int attempt = 1; attempt <= 5; attempt++) {
            assertThat(signInStatus("guess@example.test", "192.0.2.1")).isEqualTo(401);
        }
        assertThat(signInStatus("guess@example.test", "192.0.2.1")).isEqualTo(429);
        assertThat(signInStatus(" GUESS@example.test ".trim(), "192.0.2.1")).isEqualTo(429);
        assertThat(signInStatus("guess@example.test", "192.0.2.2")).isEqualTo(401);
        assertThat(signInStatus("other@example.test", "192.0.2.1")).isEqualTo(401);
    }

    private int signInStatus(String email, String address) throws Exception {
        var csrf = mockMvc.perform(get("/api/v1/auth/csrf")).andReturn().getResponse();
        return mockMvc.perform(post("/api/v1/auth/login")
                        .cookie(csrf.getCookie("XSRF-TOKEN"))
                        .header("X-XSRF-TOKEN", objectMapper.readTree(csrf.getContentAsString()).path("token").asText())
                        .with(request -> {
                            request.setRemoteAddr(address);
                            return request;
                        })
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                java.util.Map.of("email", email, "password", "not-the-password"))))
                .andReturn().getResponse().getStatus();
    }

    @Test
    void registrationRequiresACountryFromTheRegistry() throws Exception {
        assertThat(registrationStatus("twelve-chars", null)).isEqualTo(400);
        assertThat(registrationStatus("twelve-chars", "")).isEqualTo(400);
        assertThat(registrationStatus("twelve-chars", "ZZ")).isEqualTo(400);
        assertThat(registrationStatus("twelve-chars", "GHA")).isEqualTo(400);
    }

    @Test
    void theCountryListIsPublicButACountrysServicesAreNot() throws Exception {
        mockMvc.perform(get("/api/v1/countries")).andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/countries/GH")).andExpect(status().isUnauthorized());
    }

    private int registrationStatus(String password) throws Exception {
        org.mockito.Mockito.when(countryRepository.isSelectable("GH")).thenReturn(true);
        return registrationStatus(password, "GH");
    }

    private int registrationStatus(String password, String countryCode) throws Exception {
        var csrf = mockMvc.perform(get("/api/v1/auth/csrf")).andReturn().getResponse();
        JsonNode csrfToken = objectMapper.readTree(csrf.getContentAsString());
        String body = objectMapper.writeValueAsString(objectMapper.createObjectNode()
                .put("displayName", "Test Person")
                .put("email", "person@example.test")
                .put("password", password)
                .put("dateOfBirth", "1990-01-01")
                .put("termsAccepted", true)
                .put("privacyAccepted", true)
                .put("countryCode", countryCode));
        return mockMvc.perform(post("/api/v1/auth/register")
                        .cookie(csrf.getCookie("XSRF-TOKEN"))
                        .header(csrfToken.path("headerName").asText(), csrfToken.path("token").asText())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andReturn().getResponse().getStatus();
    }

    @Test
    void theSessionCookieIsProtected(
            @Autowired org.springframework.boot.autoconfigure.web.ServerProperties server) {
        var cookie = server.getServlet().getSession().getCookie();
        assertThat(cookie.getSecure()).isTrue();
        assertThat(cookie.getHttpOnly()).isTrue();
        assertThat(cookie.getSameSite())
                .isEqualTo(org.springframework.boot.web.server.Cookie.SameSite.LAX);
    }

    @Test
    void staleSessionIsDiscardedWithoutBlockingPublicCsrfBootstrap() throws Exception {
        UUID userId = UUID.randomUUID();
        FinwatchUserPrincipal stalePrincipal = new FinwatchUserPrincipal(
                userId,
                UUID.randomUUID(),
                "person@example.com",
                "Person",
                "hashed-password",
                "OWNER",
                0,
                true);
        org.mockito.Mockito.when(identityRepository.findCredentialVersion(userId))
                .thenReturn(Optional.of(1));
        MockHttpSession staleSession = new MockHttpSession();

        mockMvc.perform(get("/api/v1/auth/csrf")
                        .session(staleSession)
                        .with(user(stalePrincipal)))
                .andExpect(status().isOk());

        assertThat(staleSession.isInvalid()).isTrue();
    }

    @Test
    void authenticatedSessionWithOldCredentialVersionIsRejected() throws Exception {
        UUID userId = UUID.randomUUID();
        FinwatchUserPrincipal stalePrincipal = new FinwatchUserPrincipal(
                userId,
                UUID.randomUUID(),
                "person@example.com",
                "Person",
                "hashed-password",
                "OWNER",
                0,
                true);
        org.mockito.Mockito.when(identityRepository.findCredentialVersion(userId))
                .thenReturn(Optional.of(1));

        mockMvc.perform(get("/api/v1/auth/me").with(user(stalePrincipal)))
                .andExpect(status().isUnauthorized());
    }
}
