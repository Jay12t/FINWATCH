package com.finwatch.analytics.infrastructure;

import com.finwatch.analytics.application.AnalyticsRepository;
import com.finwatch.analytics.domain.DateSpan;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.nio.ByteBuffer;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.finwatch.ledger.infrastructure.CountedFlowsSql.FROM_FLOWS;
import static com.finwatch.ledger.infrastructure.CountedFlowsSql.TRACKED_ACCOUNT;
import static com.finwatch.ledger.infrastructure.CountedFlowsSql.WHERE_COUNTED;
import static com.finwatch.ledger.infrastructure.CountedFlowsSql.notRemoved;

@Repository
public class JdbcAnalyticsRepository implements AnalyticsRepository {
    /** A transfer is a savings move when its other side is a goal. */
    private static final String IS_SAVINGS_MOVE =
            "EXISTS (SELECT 1 FROM ledger_entries other_entry "
                    + "JOIN ledger_accounts other_ledger ON other_ledger.tenant_id = other_entry.tenant_id "
                    + "AND other_ledger.id = other_entry.ledger_account_id "
                    + "WHERE other_entry.tenant_id = transaction_record.tenant_id "
                    + "AND other_entry.transaction_id = transaction_record.id "
                    + "AND other_ledger.savings_goal_id IS NOT NULL)";
    private static final String KIND =
            "CASE WHEN reversal.id IS NOT NULL OR transaction_record.reversal_of_transaction_id IS NOT NULL "
                    + "THEN 'REVERSED' "
                    + "WHEN transaction_record.transaction_type IN ('INCOME', 'EXPENSE') "
                    + "THEN transaction_record.transaction_type "
                    + "WHEN transaction_record.transaction_type = 'OPENING_BALANCE' THEN 'OPENING' "
                    + "WHEN transaction_record.transaction_type <> 'TRANSFER' THEN 'CORRECTION' "
                    + "WHEN " + IS_SAVINGS_MOVE
                    + " THEN IF(entry.side = 'DEBIT', 'FROM_SAVINGS', 'TO_SAVINGS') "
                    + "ELSE IF(entry.side = 'DEBIT', 'TRANSFER_IN', 'TRANSFER_OUT') END";

    private final JdbcTemplate jdbcTemplate;

    public JdbcAnalyticsRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public List<Flow> flows(UUID tenantId, DateSpan span) {
        return jdbcTemplate.query(
                "SELECT account.id AS account_id, entry.currency, transaction_record.transaction_type, "
                        + "category.id AS category_id, category.name AS category_name, "
                        + "SUM(entry.amount) AS amount" + FROM_FLOWS
                        + "LEFT JOIN transaction_categories category "
                        + "ON category.tenant_id = transaction_record.tenant_id "
                        + "AND category.id = transaction_record.category_id "
                        + WHERE_COUNTED
                        + "AND transaction_record.occurred_at < ? "
                        + "AND transaction_record.transaction_type IN ('INCOME', 'EXPENSE') "
                        + "GROUP BY account.id, entry.currency, transaction_record.transaction_type, "
                        + "category.id, category.name",
                (resultSet, rowNum) -> new Flow(
                        uuid(resultSet.getBytes("account_id")),
                        resultSet.getString("currency"),
                        "INCOME".equals(resultSet.getString("transaction_type")),
                        uuid(resultSet.getBytes("category_id")),
                        resultSet.getString("category_name"),
                        resultSet.getBigDecimal("amount")),
                bytes(tenantId), span.from(), span.to().plusDays(1));
    }

    @Override
    public List<Movement> movements(UUID tenantId, DateSpan span) {
        return jdbcTemplate.query(
                "SELECT account.id AS account_id, " + KIND + " AS kind, "
                        + "SUM(IF(entry.side = 'DEBIT', entry.amount, -entry.amount)) AS amount" + FROM_FLOWS
                        + "WHERE transaction_record.tenant_id = ? AND transaction_record.status = 'POSTED' "
                        + "AND transaction_record.occurred_at >= ? AND transaction_record.occurred_at < ? "
                        + "GROUP BY account.id, kind",
                (resultSet, rowNum) -> new Movement(
                        uuid(resultSet.getBytes("account_id")),
                        Kind.valueOf(resultSet.getString("kind")),
                        resultSet.getBigDecimal("amount")),
                bytes(tenantId), span.from(), span.to().plusDays(1));
    }

    @Override
    public List<SavingsDay> savingsByDay(UUID tenantId, DateSpan span) {
        return jdbcTemplate.query(
                "SELECT ledger.savings_goal_id, entry.currency, DATE(transaction_record.occurred_at) AS day, "
                        + "SUM(IF(entry.side = 'DEBIT', entry.amount, 0)) AS contributed, "
                        + "SUM(IF(entry.side = 'CREDIT', entry.amount, 0)) AS withdrawn "
                        + "FROM ledger_accounts ledger "
                        + "JOIN ledger_entries entry ON entry.tenant_id = ledger.tenant_id "
                        + "AND entry.ledger_account_id = ledger.id "
                        + "JOIN financial_transactions transaction_record "
                        + "ON transaction_record.tenant_id = entry.tenant_id "
                        + "AND transaction_record.id = entry.transaction_id "
                        + "WHERE ledger.tenant_id = ? AND ledger.savings_goal_id IS NOT NULL "
                        + "AND transaction_record.status = 'POSTED' "
                        + "AND transaction_record.occurred_at >= ? AND transaction_record.occurred_at < ? "
                        + "GROUP BY ledger.savings_goal_id, entry.currency, day ORDER BY day",
                (resultSet, rowNum) -> new SavingsDay(
                        uuid(resultSet.getBytes("savings_goal_id")),
                        resultSet.getString("currency"),
                        resultSet.getObject("day", LocalDate.class),
                        resultSet.getBigDecimal("contributed"),
                        resultSet.getBigDecimal("withdrawn")),
                bytes(tenantId), span.from(), span.to().plusDays(1));
    }

    @Override
    public Map<String, LocalDate> firstRecords(UUID tenantId) {
        Map<String, LocalDate> first = new HashMap<>();
        jdbcTemplate.query(
                "SELECT entry.currency, DATE(MIN(transaction_record.occurred_at)) AS day "
                        + "FROM ledger_accounts ledger "
                        + "JOIN financial_accounts account ON account.tenant_id = ledger.tenant_id "
                        + "AND account.id = ledger.financial_account_id AND " + TRACKED_ACCOUNT + " "
                        + "JOIN ledger_entries entry ON entry.tenant_id = ledger.tenant_id "
                        + "AND entry.ledger_account_id = ledger.id "
                        + "JOIN financial_transactions transaction_record "
                        + "ON transaction_record.tenant_id = entry.tenant_id "
                        + "AND transaction_record.id = entry.transaction_id "
                        + "WHERE ledger.tenant_id = ? AND transaction_record.status = 'POSTED' "
                        + "AND " + notRemoved("transaction_record") + " GROUP BY entry.currency",
                resultSet -> {
                    first.put(resultSet.getString("currency"), resultSet.getObject("day", LocalDate.class));
                },
                bytes(tenantId));
        return first;
    }

    private static byte[] bytes(UUID value) {
        return ByteBuffer.allocate(16)
                .putLong(value.getMostSignificantBits())
                .putLong(value.getLeastSignificantBits())
                .array();
    }

    private static UUID uuid(byte[] value) {
        if (value == null) {
            return null;
        }
        ByteBuffer buffer = ByteBuffer.wrap(value);
        return new UUID(buffer.getLong(), buffer.getLong());
    }
}
