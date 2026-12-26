package com.finwatch.dashboard.infrastructure;

import com.finwatch.dashboard.application.DashboardRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Repository
public class JdbcDashboardRepository implements DashboardRepository {
    private static final String TRACKED_FLOWS =
            " FROM financial_transactions transaction_record "
                    + "JOIN ledger_entries entry ON entry.tenant_id = transaction_record.tenant_id "
                    + "AND entry.transaction_id = transaction_record.id "
                    + "JOIN ledger_accounts ledger ON ledger.tenant_id = entry.tenant_id "
                    + "AND ledger.id = entry.ledger_account_id "
                    + "JOIN financial_accounts account ON account.tenant_id = ledger.tenant_id "
                    + "AND account.id = ledger.financial_account_id "
                    + "AND account.include_in_tracking = TRUE AND account.status <> 'ARCHIVED' "
                    + "LEFT JOIN financial_transactions reversal "
                    + "ON reversal.tenant_id = transaction_record.tenant_id "
                    + "AND reversal.reversal_of_transaction_id = transaction_record.id "
                    + "AND reversal.status = 'POSTED' ";
    private static final String POSTED_IN_RANGE =
            "WHERE transaction_record.tenant_id = ? AND transaction_record.status = 'POSTED' "
                    + "AND reversal.id IS NULL AND transaction_record.occurred_at >= ? ";

    private final JdbcTemplate jdbcTemplate;

    public JdbcDashboardRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public Map<UUID, BigDecimal> accountBalances(UUID tenantId, LocalDate to) {
        List<Object> parameters = new ArrayList<>(List.of(bytes(tenantId)));
        String until = until(to, parameters);
        Map<UUID, BigDecimal> balances = new HashMap<>();
        jdbcTemplate.query(
                "SELECT ledger.financial_account_id, "
                        + "SUM(IF(entry.side = 'DEBIT', entry.amount, -entry.amount)) AS balance "
                        + "FROM ledger_accounts ledger "
                        + "JOIN ledger_entries entry ON entry.tenant_id = ledger.tenant_id "
                        + "AND entry.ledger_account_id = ledger.id "
                        + "JOIN financial_transactions transaction_record "
                        + "ON transaction_record.tenant_id = entry.tenant_id "
                        + "AND transaction_record.id = entry.transaction_id "
                        + "WHERE ledger.tenant_id = ? AND ledger.financial_account_id IS NOT NULL "
                        + "AND transaction_record.status = 'POSTED'" + until
                        + " GROUP BY ledger.financial_account_id",
                resultSet -> {
                    balances.put(uuid(resultSet.getBytes("financial_account_id")),
                            resultSet.getBigDecimal("balance"));
                },
                parameters.toArray());
        return balances;
    }

    @Override
    public List<DailyFlow> dailyFlows(UUID tenantId, LocalDate from, LocalDate to) {
        List<Object> parameters = new ArrayList<>(List.of(bytes(tenantId), from));
        String until = until(to, parameters);
        return jdbcTemplate.query(
                "SELECT entry.currency, DATE(transaction_record.occurred_at) AS day, "
                        + "SUM(IF(transaction_record.transaction_type = 'INCOME', entry.amount, 0)) AS income, "
                        + "SUM(IF(transaction_record.transaction_type = 'EXPENSE', entry.amount, 0)) AS expenses"
                        + TRACKED_FLOWS + POSTED_IN_RANGE
                        + "AND transaction_record.transaction_type IN ('INCOME', 'EXPENSE')" + until
                        + " GROUP BY entry.currency, day ORDER BY day, entry.currency",
                (resultSet, rowNum) -> new DailyFlow(
                        resultSet.getString("currency"),
                        resultSet.getObject("day", LocalDate.class),
                        resultSet.getBigDecimal("income"),
                        resultSet.getBigDecimal("expenses")),
                parameters.toArray());
    }

    @Override
    public List<BalanceChange> balanceChanges(UUID tenantId, LocalDate from) {
        String opening = "transaction_record.transaction_type IN ('OPENING_BALANCE', 'BALANCE_ADJUSTMENT')";
        return jdbcTemplate.query(
                "SELECT currency, day, amount, opening FROM ("
                        + "SELECT entry.currency, " + opening + " AS opening, "
                        + "DATE(MIN(IF(" + opening + ", first_record.occurred_at, transaction_record.occurred_at))) AS day, "
                        + "MIN(transaction_record.created_at) AS created_at, "
                        + "SUM(IF(entry.side = 'DEBIT', entry.amount, -entry.amount)) AS amount "
                        + "FROM ledger_accounts ledger "
                        + "JOIN financial_accounts account ON account.tenant_id = ledger.tenant_id "
                        + "AND account.id = ledger.financial_account_id "
                        + "AND account.include_in_tracking = TRUE AND account.status <> 'ARCHIVED' "
                        + "JOIN ledger_entries entry ON entry.tenant_id = ledger.tenant_id "
                        + "AND entry.ledger_account_id = ledger.id "
                        + "JOIN financial_transactions transaction_record "
                        + "ON transaction_record.tenant_id = entry.tenant_id "
                        + "AND transaction_record.id = entry.transaction_id AND transaction_record.status = 'POSTED' "
                        + "JOIN (SELECT earliest.ledger_account_id, MIN(first_transaction.occurred_at) AS occurred_at "
                        + "FROM ledger_entries earliest JOIN financial_transactions first_transaction "
                        + "ON first_transaction.tenant_id = earliest.tenant_id "
                        + "AND first_transaction.id = earliest.transaction_id AND first_transaction.status = 'POSTED' "
                        + "WHERE earliest.tenant_id = ? GROUP BY earliest.ledger_account_id) first_record "
                        + "ON first_record.ledger_account_id = ledger.id "
                        + "WHERE ledger.tenant_id = ? "
                        + "GROUP BY entry.currency, opening, IF(" + opening + ", ledger.id, transaction_record.id)"
                        + ") changes WHERE day >= ? AND amount <> 0 ORDER BY day, opening DESC, created_at",
                (resultSet, rowNum) -> new BalanceChange(
                        resultSet.getString("currency"),
                        resultSet.getObject("day", LocalDate.class),
                        resultSet.getBigDecimal("amount"),
                        resultSet.getBoolean("opening")),
                bytes(tenantId),
                bytes(tenantId),
                from);
    }

    @Override
    public List<CategorySpending> spendingByCategory(UUID tenantId, LocalDate from, LocalDate to) {
        List<Object> parameters = new ArrayList<>(List.of(bytes(tenantId), from));
        String until = until(to, parameters);
        return jdbcTemplate.query(
                "SELECT entry.currency, category.id AS category_id, category.name AS category_name, "
                        + "SUM(entry.amount) AS amount" + TRACKED_FLOWS
                        + "LEFT JOIN transaction_categories category "
                        + "ON category.tenant_id = transaction_record.tenant_id "
                        + "AND category.id = transaction_record.category_id "
                        + POSTED_IN_RANGE
                        + "AND transaction_record.transaction_type = 'EXPENSE'" + until
                        + " GROUP BY entry.currency, category.id, category.name "
                        + "ORDER BY amount DESC, category.name",
                (resultSet, rowNum) -> new CategorySpending(
                        resultSet.getString("currency"),
                        uuid(resultSet.getBytes("category_id")),
                        resultSet.getString("category_name"),
                        resultSet.getBigDecimal("amount")),
                parameters.toArray());
    }

    private static String until(LocalDate to, List<Object> parameters) {
        if (to == null) {
            return "";
        }
        parameters.add(to.plusDays(1));
        return " AND transaction_record.occurred_at < ?";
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
