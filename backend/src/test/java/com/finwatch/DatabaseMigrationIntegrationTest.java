package com.finwatch;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.containers.MySQLContainer;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
class DatabaseMigrationIntegrationTest {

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
    private Flyway flyway;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void appliesFoundationMigrationToMysql() {
        Integer requiredTableCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM information_schema.tables "
                        + "WHERE table_schema = DATABASE() "
                        + "AND table_name IN ('tenants', 'users', 'tenant_memberships', "
                        + "'email_verification_tokens', 'password_reset_tokens', 'financial_accounts', "
                        + "'ledger_accounts', 'transaction_categories', 'financial_transactions', "
                        + "'ledger_entries', 'ledger_audit_events', "
                        + "'email_verification_codes', 'user_security_questions', 'savings_goals', "
                        + "'investment_holdings', 'country_institutions', 'passkeys', 'consents', 'consent_scopes', 'consent_events', 'provider_connections', "
                        + "'provider_connection_secrets', 'provider_authorization_attempts', 'linked_accounts', "
                        + "'provider_connection_events', 'provider_webhook_events', 'provider_institutions', "
                        + "'external_transactions', 'external_balances', "
                        + "'countries', 'country_identity_documents', 'integration_providers', "
                        + "'country_integration_providers', 'identity_audit_events')",
                Integer.class);
        Integer credentialVersionColumnCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM information_schema.columns "
                        + "WHERE table_schema = DATABASE() AND table_name = 'users' "
                        + "AND column_name = 'credential_version'",
                Integer.class);
        Integer accountClassColumnCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM information_schema.columns "
                        + "WHERE table_schema = DATABASE() AND table_name = 'financial_accounts' "
                        + "AND column_name = 'account_class'",
                Integer.class);
        Integer balancePrecision = jdbcTemplate.queryForObject(
                "SELECT numeric_precision FROM information_schema.columns "
                        + "WHERE table_schema = DATABASE() AND table_name = 'financial_accounts' "
                        + "AND column_name = 'current_balance'",
                Integer.class);
        Integer balanceScale = jdbcTemplate.queryForObject(
                "SELECT numeric_scale FROM information_schema.columns "
                        + "WHERE table_schema = DATABASE() AND table_name = 'financial_accounts' "
                        + "AND column_name = 'current_balance'",
                Integer.class);
        Integer reconciliationViewCount = jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM information_schema.views "
                                + "WHERE table_schema = DATABASE() "
                                + "AND table_name = 'v_ledger_balance_reconciliation'",
                        Integer.class);

        assertThat(requiredTableCount).isEqualTo(34);
        assertThat(credentialVersionColumnCount).isEqualTo(1);
        assertThat(accountClassColumnCount).isEqualTo(1);
        assertThat(balancePrecision).isEqualTo(24);
        assertThat(balanceScale).isEqualTo(8);
        assertThat(reconciliationViewCount).isEqualTo(1);
        assertThat(flyway.info().applied()).hasSize(17);
    }
}
