package com.finwatch.account.infrastructure;

import com.finwatch.account.application.FinancialAccountRepository;
import com.finwatch.account.domain.AccountStatus;
import com.finwatch.account.domain.AccountClass;
import com.finwatch.account.domain.AccountType;
import com.finwatch.account.domain.FinancialAccount;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.nio.ByteBuffer;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class JdbcFinancialAccountRepository implements FinancialAccountRepository {
    private static final String ACCOUNT_COLUMNS =
            "id, tenant_id, name, account_type, account_class, provider_name, account_number_last4, "
                    + "currency, current_balance, "
                    + "status, include_in_tracking, created_at, updated_at";

    private final JdbcTemplate jdbcTemplate;

    public JdbcFinancialAccountRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public FinancialAccount create(FinancialAccount account) {
        jdbcTemplate.update(
                "INSERT INTO financial_accounts "
                        + "(id, tenant_id, name, account_type, account_class, provider_name, account_number_last4, "
                        + "currency, current_balance, status, include_in_tracking) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                bytes(account.id()),
                bytes(account.tenantId()),
                account.name(),
                account.type().name(),
                account.accountClass().name(),
                account.providerName(),
                account.accountNumberLast4(),
                account.currency(),
                account.currentBalance(),
                account.status().name(),
                account.includeInTracking());
        return findByIdAndTenantId(account.id(), account.tenantId()).orElseThrow();
    }

    @Override
    public List<FinancialAccount> findAllByTenantId(UUID tenantId, boolean includeArchived) {
        String sql = "SELECT " + ACCOUNT_COLUMNS + " FROM financial_accounts WHERE tenant_id = ?"
                + (includeArchived ? "" : " AND status <> 'ARCHIVED'")
                + " ORDER BY created_at DESC, id";
        return jdbcTemplate.query(sql, ROW_MAPPER, bytes(tenantId));
    }

    @Override
    public Optional<FinancialAccount> findByIdAndTenantId(UUID accountId, UUID tenantId) {
        return find(accountId, tenantId, "");
    }

    @Override
    public Optional<FinancialAccount> findByIdAndTenantIdForUpdate(UUID accountId, UUID tenantId) {
        return find(accountId, tenantId, " FOR UPDATE");
    }

    private Optional<FinancialAccount> find(UUID accountId, UUID tenantId, String lock) {
        List<FinancialAccount> accounts = jdbcTemplate.query(
                "SELECT " + ACCOUNT_COLUMNS + " FROM financial_accounts WHERE id = ? AND tenant_id = ?" + lock,
                ROW_MAPPER,
                bytes(accountId),
                bytes(tenantId));
        return accounts.stream().findFirst();
    }

    @Override
    public Optional<FinancialAccount> update(FinancialAccount account) {
        int updated = jdbcTemplate.update(
                "UPDATE financial_accounts SET name = ?, account_type = ?, account_class = ?, "
                        + "provider_name = ?, account_number_last4 = ?, currency = ?, status = ?, include_in_tracking = ? "
                        + "WHERE id = ? AND tenant_id = ?",
                account.name(),
                account.type().name(),
                account.accountClass().name(),
                account.providerName(),
                account.accountNumberLast4(),
                account.currency(),
                account.status().name(),
                account.includeInTracking(),
                bytes(account.id()),
                bytes(account.tenantId()));
        return updated == 1
                ? findByIdAndTenantId(account.id(), account.tenantId())
                : Optional.empty();
    }

    @Override
    public void updateBalance(FinancialAccount account) {
        int updated = jdbcTemplate.update(
                "UPDATE financial_accounts SET current_balance = ? WHERE id = ? AND tenant_id = ?",
                account.currentBalance(),
                bytes(account.id()),
                bytes(account.tenantId()));
        if (updated != 1) {
            throw new IllegalStateException("Account balance could not be updated");
        }
    }

    private static final RowMapper<FinancialAccount> ROW_MAPPER = JdbcFinancialAccountRepository::mapAccount;

    private static FinancialAccount mapAccount(ResultSet resultSet, int rowNum) throws SQLException {
        return new FinancialAccount(
                uuid(resultSet.getBytes("id")),
                uuid(resultSet.getBytes("tenant_id")),
                resultSet.getString("name"),
                AccountType.valueOf(resultSet.getString("account_type")),
                AccountClass.valueOf(resultSet.getString("account_class")),
                resultSet.getString("provider_name"),
                resultSet.getString("account_number_last4"),
                resultSet.getString("currency"),
                resultSet.getBigDecimal("current_balance"),
                AccountStatus.valueOf(resultSet.getString("status")),
                resultSet.getBoolean("include_in_tracking"),
                resultSet.getTimestamp("created_at").toLocalDateTime(),
                resultSet.getTimestamp("updated_at").toLocalDateTime());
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
