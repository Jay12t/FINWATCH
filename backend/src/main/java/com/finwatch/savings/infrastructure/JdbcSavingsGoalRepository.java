package com.finwatch.savings.infrastructure;

import com.finwatch.savings.application.SavingsGoalRepository;
import com.finwatch.savings.domain.SavingsGoal;
import com.finwatch.savings.domain.SavingsGoalStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.nio.ByteBuffer;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class JdbcSavingsGoalRepository implements SavingsGoalRepository {
    private static final LocalDate END_OF_TIME = LocalDate.of(9999, 12, 31);
    /** Parameters: the first day whose movements are not counted, then the tenant. */
    private static final String SELECT_GOAL =
            "SELECT goal.*, account.name AS funding_account_name, "
                    + "COALESCE(SUM(IF(entry.side = 'DEBIT', entry.amount, 0)), 0) AS contributed, "
                    + "COALESCE(SUM(IF(entry.side = 'CREDIT', entry.amount, 0)), 0) AS withdrawn "
                    + "FROM savings_goals goal "
                    + "JOIN financial_accounts account ON account.tenant_id = goal.tenant_id "
                    + "AND account.id = goal.funding_account_id "
                    + "JOIN ledger_accounts ledger ON ledger.tenant_id = goal.tenant_id "
                    + "AND ledger.savings_goal_id = goal.id "
                    + "LEFT JOIN (ledger_entries entry JOIN financial_transactions transaction_record "
                    + "ON transaction_record.tenant_id = entry.tenant_id "
                    + "AND transaction_record.id = entry.transaction_id "
                    + "AND transaction_record.status = 'POSTED' AND transaction_record.occurred_at < ?) "
                    + "ON entry.tenant_id = ledger.tenant_id AND entry.ledger_account_id = ledger.id "
                    + "WHERE goal.tenant_id = ?";
    private static final String GROUP_BY_GOAL = " GROUP BY goal.id, account.name";
    private static final String MOVEMENTS =
            " FROM ledger_accounts ledger "
                    + "JOIN ledger_entries entry ON entry.tenant_id = ledger.tenant_id "
                    + "AND entry.ledger_account_id = ledger.id "
                    + "JOIN financial_transactions transaction_record "
                    + "ON transaction_record.tenant_id = entry.tenant_id "
                    + "AND transaction_record.id = entry.transaction_id AND transaction_record.status = 'POSTED' "
                    + "JOIN ledger_entries other_entry ON other_entry.tenant_id = entry.tenant_id "
                    + "AND other_entry.transaction_id = entry.transaction_id AND other_entry.id <> entry.id "
                    + "JOIN ledger_accounts other_ledger ON other_ledger.tenant_id = other_entry.tenant_id "
                    + "AND other_ledger.id = other_entry.ledger_account_id "
                    + "JOIN financial_accounts account ON account.tenant_id = other_ledger.tenant_id "
                    + "AND account.id = other_ledger.financial_account_id "
                    + "WHERE ledger.tenant_id = ? AND ledger.savings_goal_id = ?";

    private final JdbcTemplate jdbcTemplate;

    public JdbcSavingsGoalRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /** A database trigger creates the goal's ledger account in the same statement. */
    @Override
    public void create(SavingsGoal goal, String idempotencyKey, byte[] requestHash) {
        jdbcTemplate.update(
                "INSERT INTO savings_goals (id, tenant_id, name, description, target_amount, currency, "
                        + "target_date, funding_account_id, status, idempotency_key, request_hash) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                bytes(goal.id()),
                bytes(goal.tenantId()),
                goal.name(),
                goal.description(),
                goal.targetAmount(),
                goal.currency(),
                goal.targetDate(),
                bytes(goal.fundingAccountId()),
                goal.status().name(),
                idempotencyKey,
                requestHash);
    }

    @Override
    public Optional<StoredRequest> findByIdempotencyKey(UUID tenantId, String idempotencyKey) {
        return jdbcTemplate.query(
                        "SELECT id, request_hash FROM savings_goals WHERE tenant_id = ? AND idempotency_key = ?",
                        (resultSet, rowNum) -> new StoredRequest(
                                uuid(resultSet.getBytes("id")), resultSet.getBytes("request_hash")),
                        bytes(tenantId),
                        idempotencyKey)
                .stream()
                .findFirst();
    }

    @Override
    public boolean lock(UUID tenantId, UUID goalId) {
        return !jdbcTemplate.query(
                "SELECT id FROM savings_goals WHERE tenant_id = ? AND id = ? FOR UPDATE",
                (resultSet, rowNum) -> true,
                bytes(tenantId),
                bytes(goalId)).isEmpty();
    }

    @Override
    public Optional<FundedGoal> find(UUID tenantId, UUID goalId) {
        return jdbcTemplate.query(
                        SELECT_GOAL + " AND goal.id = ?" + GROUP_BY_GOAL,
                        JdbcSavingsGoalRepository::mapGoal,
                        END_OF_TIME,
                        bytes(tenantId),
                        bytes(goalId))
                .stream()
                .findFirst();
    }

    @Override
    public List<FundedGoal> findAll(UUID tenantId, LocalDate asOf) {
        return jdbcTemplate.query(
                SELECT_GOAL + GROUP_BY_GOAL + " ORDER BY goal.target_date, goal.created_at, goal.id",
                JdbcSavingsGoalRepository::mapGoal,
                asOf == null ? END_OF_TIME : asOf.plusDays(1),
                bytes(tenantId));
    }

    @Override
    public void update(SavingsGoal goal) {
        jdbcTemplate.update(
                "UPDATE savings_goals SET name = ?, description = ?, target_amount = ?, target_date = ?, "
                        + "funding_account_id = ?, status = ?, completed_at = ? WHERE tenant_id = ? AND id = ?",
                goal.name(),
                goal.description(),
                goal.targetAmount(),
                goal.targetDate(),
                bytes(goal.fundingAccountId()),
                goal.status().name(),
                goal.completedAt(),
                bytes(goal.tenantId()),
                bytes(goal.id()));
    }

    @Override
    public List<Movement> findMovements(UUID tenantId, UUID goalId, int limit, long offset) {
        return jdbcTemplate.query(
                "SELECT transaction_record.id, transaction_record.occurred_at, transaction_record.posted_at, "
                        + "entry.side, entry.amount, entry.currency, account.id AS account_id, "
                        + "account.name AS account_name" + MOVEMENTS
                        + " ORDER BY DATE(transaction_record.occurred_at) DESC, "
                        + "transaction_record.created_at DESC, transaction_record.id LIMIT ? OFFSET ?",
                (resultSet, rowNum) -> new Movement(
                        uuid(resultSet.getBytes("id")),
                        "DEBIT".equals(resultSet.getString("side"))
                                ? Movement.Kind.CONTRIBUTION
                                : Movement.Kind.WITHDRAWAL,
                        resultSet.getBigDecimal("amount"),
                        resultSet.getString("currency"),
                        uuid(resultSet.getBytes("account_id")),
                        resultSet.getString("account_name"),
                        resultSet.getObject("occurred_at", LocalDateTime.class).toLocalDate(),
                        resultSet.getTimestamp("posted_at").toLocalDateTime()),
                bytes(tenantId),
                bytes(goalId),
                limit,
                offset);
    }

    @Override
    public long countMovements(UUID tenantId, UUID goalId) {
        Long count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*)" + MOVEMENTS, Long.class, bytes(tenantId), bytes(goalId));
        return count == null ? 0 : count;
    }

    private static FundedGoal mapGoal(ResultSet resultSet, int rowNum) throws SQLException {
        java.sql.Timestamp completedAt = resultSet.getTimestamp("completed_at");
        return new FundedGoal(
                new SavingsGoal(
                        uuid(resultSet.getBytes("id")),
                        uuid(resultSet.getBytes("tenant_id")),
                        resultSet.getString("name"),
                        resultSet.getString("description"),
                        resultSet.getBigDecimal("target_amount"),
                        resultSet.getString("currency"),
                        resultSet.getObject("target_date", LocalDate.class),
                        uuid(resultSet.getBytes("funding_account_id")),
                        SavingsGoalStatus.valueOf(resultSet.getString("status")),
                        completedAt == null ? null : completedAt.toLocalDateTime(),
                        resultSet.getTimestamp("created_at").toLocalDateTime(),
                        resultSet.getTimestamp("updated_at").toLocalDateTime()),
                resultSet.getString("funding_account_name"),
                resultSet.getBigDecimal("contributed"),
                resultSet.getBigDecimal("withdrawn"));
    }

    private static byte[] bytes(UUID value) {
        return ByteBuffer.allocate(16)
                .putLong(value.getMostSignificantBits())
                .putLong(value.getLeastSignificantBits())
                .array();
    }

    private static UUID uuid(byte[] value) {
        ByteBuffer buffer = ByteBuffer.wrap(value);
        return new UUID(buffer.getLong(), buffer.getLong());
    }
}
