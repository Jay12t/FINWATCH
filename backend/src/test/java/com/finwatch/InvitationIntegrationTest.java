package com.finwatch;

import com.finwatch.identity.application.EmailDelivery;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** A small launch: an invitation code and room for two people. */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(properties = {
        "finwatch.registration.invite-code=kente-star-42",
        "finwatch.registration.max-people=2",
        "finwatch.limits.emails-per-address=8"
})
@AutoConfigureMockMvc
class InvitationIntegrationTest {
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

    @MockBean
    private EmailDelivery emailDelivery;

    @Test
    void onlyInvitedPeopleJoinUntilItIsFull() throws Exception {
        assertThat(mockMvc.perform(get("/api/v1/auth/registration")).andReturn().getResponse().getContentAsString())
                .isEqualTo("{\"invitationRequired\":true}");
        assertThat(register("first@example.test", null).getStatus()).isEqualTo(400);
        assertThat(register("first@example.test", "kente-star-43").getStatus()).isEqualTo(400);
        assertThat(people()).isZero();

        assertThat(register("first@example.test", "Kente-Star-42 ").getStatus()).isEqualTo(202);
        // Someone who never confirmed their email gives the place back after a day.
        jdbcTemplate.update("UPDATE users SET created_at = CURRENT_TIMESTAMP(6) - INTERVAL 2 DAY");
        assertThat(register("second@example.test", "kente-star-42").getStatus()).isEqualTo(202);
        jdbcTemplate.update("UPDATE users SET status = 'ACTIVE'");

        MockHttpServletResponse newcomer = register("third@example.test", "kente-star-42");
        MockHttpServletResponse member = register("first@example.test", "kente-star-42");
        assertThat(newcomer.getStatus()).isEqualTo(409).isEqualTo(member.getStatus());
        // The same words for both, so nobody can find out who is registered.
        assertThat(newcomer.getContentAsString()).isEqualTo(member.getContentAsString()).contains("full for now");
        assertThat(people()).isEqualTo(2);

        // Guessing the code runs into the same limit as sending emails.
        assertThat(register("guess@example.test", "guess-number-1").getStatus()).isEqualTo(400);
        assertThat(register("guess@example.test", "guess-number-2").getStatus()).isEqualTo(400);
        assertThat(register("guess@example.test", "kente-star-42").getStatus()).isEqualTo(429);
    }

    private Integer people() {
        return jdbcTemplate.queryForObject("SELECT COUNT(*) FROM users", Integer.class);
    }

    private MockHttpServletResponse register(String email, String code) throws Exception {
        return mockMvc.perform(post("/api/v1/auth/register").with(csrf()).contentType(APPLICATION_JSON)
                .content("{\"email\":\"" + email + "\",\"displayName\":\"Invited Person\","
                        + "\"password\":\"correct-horse-battery\",\"dateOfBirth\":\"1990-01-01\","
                        + "\"termsAccepted\":true,\"privacyAccepted\":true,\"countryCode\":\"GH\""
                        + (code == null ? "" : ",\"inviteCode\":\"" + code + "\"") + "}"))
                .andReturn().getResponse();
    }
}
