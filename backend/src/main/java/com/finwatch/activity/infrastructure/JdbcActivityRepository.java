package com.finwatch.activity.infrastructure;

import com.finwatch.activity.application.ActivityRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;

@Repository
class JdbcActivityRepository implements ActivityRepository {
    private final JdbcTemplate jdbcTemplate;

    JdbcActivityRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public long activePeople() {
        return count("SELECT COUNT(*) FROM users WHERE status = 'ACTIVE'");
    }

    @Override
    public long openAccounts() {
        return count("SELECT COUNT(*) FROM financial_accounts WHERE status <> 'ARCHIVED'");
    }

    @Override
    public long openSavingsGoals() {
        return count("SELECT COUNT(*) FROM savings_goals WHERE status <> 'CANCELLED'");
    }

    @Override
    public Map<LocalDate, Long> recordsAddedSince(LocalDate from) {
        Map<LocalDate, Long> days = new HashMap<>();
        jdbcTemplate.query(
                "SELECT DATE(created_at) AS day, COUNT(*) AS added FROM financial_transactions "
                        + "WHERE status = 'POSTED' AND created_at >= ? GROUP BY day",
                resultSet -> {
                    days.put(resultSet.getObject("day", LocalDate.class), resultSet.getLong("added"));
                },
                from);
        return days;
    }

    private long count(String sql) {
        Long value = jdbcTemplate.queryForObject(sql, Long.class);
        return value == null ? 0 : value;
    }
}
