package com.finwatch;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers(disabledWithoutDocker = true)
class PopulatedLedgerMigrationIntegrationTest {

    @Container
    private static final MySQLContainer<?> MYSQL =
            new MySQLContainer<>("mysql:8.4").withCommand("--log-bin-trust-function-creators=1");

    @Test
    void upgradesPopulatedV4AccountsWithoutChangingTheirBalances() {
        DriverManagerDataSource dataSource =
                new DriverManagerDataSource(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());
        Flyway v4 = Flyway.configure()
                .dataSource(dataSource)
                .locations("classpath:db/migration")
                .target(MigrationVersion.fromVersion("4"))
                .load();
        v4.migrate();

        JdbcTemplate jdbcTemplate = new JdbcTemplate(dataSource);
        UUID tenantId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();
        UUID positiveAccountId = UUID.randomUUID();
        UUID negativeAccountId = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO tenants (id, name, status, tenant_type) VALUES (?, ?, 'ACTIVE', 'PERSONAL')",
                bytes(tenantId),
                "Migration test tenant");
        jdbcTemplate.update(
                "INSERT INTO users (id, email, display_name, password_hash, status) "
                        + "VALUES (?, ?, ?, ?, 'ACTIVE')",
                bytes(ownerId),
                "ledger-migration-" + UUID.randomUUID() + "@example.test",
                "Migration Owner",
                "test-password-hash");
        jdbcTemplate.update(
                "INSERT INTO tenant_memberships (id, tenant_id, user_id, role, status) "
                        + "VALUES (?, ?, ?, 'OWNER', 'ACTIVE')",
                bytes(UUID.randomUUID()),
                bytes(tenantId),
                bytes(ownerId));
        insertV4Account(jdbcTemplate, tenantId, positiveAccountId, "Positive", new BigDecimal("125.125"));
        insertV4Account(jdbcTemplate, tenantId, negativeAccountId, "Negative", new BigDecimal("-42.75"));

        Flyway full = Flyway.configure()
                .dataSource(dataSource)
                .locations("classpath:db/migration")
                .load();
        full.migrate();

        assertThat(readBalance(jdbcTemplate, positiveAccountId))
                .isEqualByComparingTo("125.125");
        assertThat(readBalance(jdbcTemplate, negativeAccountId))
                .isEqualByComparingTo("-42.75");
        assertOpeningJournal(
                jdbcTemplate, tenantId, positiveAccountId, "DEBIT", "CREDIT", "125.125");
        assertOpeningJournal(
                jdbcTemplate, tenantId, negativeAccountId, "CREDIT", "DEBIT", "42.75");

        Integer linkedLedgerAccounts = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM ledger_accounts WHERE tenant_id = ? AND financial_account_id IN (?, ?)",
                Integer.class,
                bytes(tenantId),
                bytes(positiveAccountId),
                bytes(negativeAccountId));
        Integer openingTransactions = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM financial_transactions "
                        + "WHERE tenant_id = ? AND transaction_type = 'OPENING_BALANCE' AND status = 'POSTED'",
                Integer.class,
                bytes(tenantId));
        Integer reconciliationDifferences = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM v_ledger_balance_reconciliation "
                        + "WHERE tenant_id = ? AND difference <> 0",
                Integer.class,
                bytes(tenantId));
        Integer migrationActorCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM financial_transactions "
                        + "WHERE tenant_id = ? AND actor_id = ?",
                Integer.class,
                bytes(tenantId),
                bytes(ownerId));

        assertThat(linkedLedgerAccounts).isEqualTo(2);
        assertThat(openingTransactions).isEqualTo(2);
        assertThat(reconciliationDifferences).isZero();
        assertThat(migrationActorCount).isEqualTo(2);
        assertThat(full.info().applied()).hasSize(15);
    }

    private static void insertV4Account(
            JdbcTemplate jdbcTemplate,
            UUID tenantId,
            UUID accountId,
            String name,
            BigDecimal balance) {
        jdbcTemplate.update(
                "INSERT INTO financial_accounts "
                        + "(id, tenant_id, name, account_type, currency, current_balance) "
                        + "VALUES (?, ?, ?, 'BANK', 'GHS', ?)",
                bytes(accountId),
                bytes(tenantId),
                name,
                balance);
    }

    private static BigDecimal readBalance(JdbcTemplate jdbcTemplate, UUID accountId) {
        return jdbcTemplate.queryForObject(
                "SELECT current_balance FROM financial_accounts WHERE id = ?",
                BigDecimal.class,
                bytes(accountId));
    }

    private static void assertOpeningJournal(
            JdbcTemplate jdbcTemplate,
            UUID tenantId,
            UUID accountId,
            String accountSide,
            String equitySide,
            String amount) {
        String[] sides = jdbcTemplate.queryForObject(
                "SELECT account_entry.side, equity_entry.side "
                        + "FROM financial_transactions transaction_record "
                        + "JOIN ledger_entries account_entry "
                        + "ON account_entry.tenant_id = transaction_record.tenant_id "
                        + "AND account_entry.transaction_id = transaction_record.id "
                        + "AND account_entry.line_number = 1 "
                        + "JOIN ledger_entries equity_entry "
                        + "ON equity_entry.tenant_id = transaction_record.tenant_id "
                        + "AND equity_entry.transaction_id = transaction_record.id "
                        + "AND equity_entry.line_number = 2 "
                        + "JOIN ledger_accounts account_ledger "
                        + "ON account_ledger.tenant_id = account_entry.tenant_id "
                        + "AND account_ledger.id = account_entry.ledger_account_id "
                        + "WHERE transaction_record.tenant_id = ? "
                        + "AND account_ledger.financial_account_id = ? "
                        + "AND transaction_record.transaction_type = 'OPENING_BALANCE'",
                (resultSet, rowNum) -> new String[] {
                        resultSet.getString(1),
                        resultSet.getString(2)
                },
                bytes(tenantId),
                bytes(accountId));
        BigDecimal[] amounts = jdbcTemplate.queryForObject(
                "SELECT account_entry.amount, equity_entry.amount "
                        + "FROM financial_transactions transaction_record "
                        + "JOIN ledger_entries account_entry "
                        + "ON account_entry.tenant_id = transaction_record.tenant_id "
                        + "AND account_entry.transaction_id = transaction_record.id "
                        + "AND account_entry.line_number = 1 "
                        + "JOIN ledger_entries equity_entry "
                        + "ON equity_entry.tenant_id = transaction_record.tenant_id "
                        + "AND equity_entry.transaction_id = transaction_record.id "
                        + "AND equity_entry.line_number = 2 "
                        + "JOIN ledger_accounts account_ledger "
                        + "ON account_ledger.tenant_id = account_entry.tenant_id "
                        + "AND account_ledger.id = account_entry.ledger_account_id "
                        + "WHERE transaction_record.tenant_id = ? "
                        + "AND account_ledger.financial_account_id = ? "
                        + "AND transaction_record.transaction_type = 'OPENING_BALANCE'",
                (resultSet, rowNum) -> new BigDecimal[] {
                        resultSet.getBigDecimal(1),
                        resultSet.getBigDecimal(2)
                },
                bytes(tenantId),
                bytes(accountId));

        assertThat(sides).containsExactly(accountSide, equitySide);
        assertThat(amounts[0]).isEqualByComparingTo(amount);
        assertThat(amounts[1]).isEqualByComparingTo(amount);
    }

    private static byte[] bytes(UUID value) {
        return ByteBuffer.allocate(16)
                .putLong(value.getMostSignificantBits())
                .putLong(value.getLeastSignificantBits())
                .array();
    }
}
