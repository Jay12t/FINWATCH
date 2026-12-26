package com.finwatch;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import static com.finwatch.identity.infrastructure.JdbcIdentityRepository.bytes;
import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers(disabledWithoutDocker = true)
class CountryMigrationIntegrationTest {
    private static final String USERS =
            "SELECT * FROM users ORDER BY email";

    @Container
    private static final MySQLContainer<?> MYSQL =
            new MySQLContainer<>("mysql:8.4").withCommand("--log-bin-trust-function-creators=1");

    @Test
    void upgradingFromVersionSevenChangesNoExistingUser() {
        var dataSource = new DriverManagerDataSource(
                MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());
        JdbcTemplate jdbcTemplate = new JdbcTemplate(dataSource);
        Flyway.configure().dataSource(dataSource).locations("classpath:db/migration").target("7").load().migrate();
        insertUser(jdbcTemplate, "no-country", null, "ACTIVE");
        insertUser(jdbcTemplate, "pending", null, "PENDING_VERIFICATION");
        // Version 7 accepted every ISO code, so the new foreign key must accept all of them too.
        for (String code : Locale.getISOCountries()) {
            insertUser(jdbcTemplate, "from-" + code, code, "ACTIVE");
        }
        List<String> before = snapshot(jdbcTemplate);

        Flyway.configure().dataSource(dataSource).locations("classpath:db/migration").load().migrate();

        assertThat(snapshot(jdbcTemplate)).isEqualTo(before).hasSize(Locale.getISOCountries().length + 2);
    }

    private static List<String> snapshot(JdbcTemplate jdbcTemplate) {
        return jdbcTemplate.query(USERS, (rs, rowNum) -> {
            StringBuilder row = new StringBuilder();
            for (int column = 1; column <= rs.getMetaData().getColumnCount(); column++) {
                row.append(Map.entry(rs.getMetaData().getColumnName(column), String.valueOf(rs.getString(column))));
            }
            return row.toString();
        });
    }

    private static void insertUser(JdbcTemplate jdbcTemplate, String name, String country, String status) {
        jdbcTemplate.update("INSERT INTO users (id, email, display_name, password_hash, status, country_code) "
                        + "VALUES (?, ?, ?, 'test-hash', ?, ?)",
                bytes(UUID.randomUUID()), name + "@example.test", name, status, country);
    }
}
