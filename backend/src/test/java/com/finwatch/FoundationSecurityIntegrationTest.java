package com.finwatch;

import com.finwatch.account.application.FinancialAccountRepository;
import com.finwatch.account.application.FinancialAccountLedgerProvisioner;
import com.finwatch.identity.infrastructure.JdbcIdentityRepository;
import com.finwatch.identity.application.FinwatchUserPrincipal;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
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

    @Autowired
    private MockMvc mockMvc;

    @Test
    void healthEndpointIsPublic() throws Exception {
        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk());
    }

    @Test
    void businessApiRequiresAnAuthenticatedSession() throws Exception {
        mockMvc.perform(get("/api/v1/accounts"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void csrfBootstrapIsPublic() throws Exception {
        mockMvc.perform(get("/api/v1/auth/csrf"))
                .andExpect(status().isOk());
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
