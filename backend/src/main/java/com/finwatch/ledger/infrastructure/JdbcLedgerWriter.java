package com.finwatch.ledger.infrastructure;

import com.finwatch.account.domain.AccountClass;
import com.finwatch.ledger.domain.EntrySide;
import com.finwatch.ledger.domain.FinancialTransaction;
import com.finwatch.ledger.domain.LedgerAccount;
import com.finwatch.ledger.domain.LedgerEntry;
import com.finwatch.ledger.domain.LedgerJournal;
import com.finwatch.ledger.domain.SystemAccountCode;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.nio.ByteBuffer;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

/** Ledger statements shared by opening balances and transaction posting. Callers own the transaction. */
final class JdbcLedgerWriter {
    private static final String ACCOUNT_COLUMNS =
            "id, tenant_id, account_class, normal_side, currency, financial_account_id, "
                    + "system_account_code, savings_goal_id";
    private static final RowMapper<LedgerAccount> ACCOUNT_MAPPER = (resultSet, rowNum) -> {
        String accountClass = resultSet.getString("account_class");
        String systemCode = resultSet.getString("system_account_code");
        return new LedgerAccount(
                uuid(resultSet.getBytes("id")),
                uuid(resultSet.getBytes("tenant_id")),
                accountClass == null ? null : AccountClass.valueOf(accountClass),
                EntrySide.valueOf(resultSet.getString("normal_side")),
                resultSet.getString("currency"),
                uuid(resultSet.getBytes("financial_account_id")),
                systemCode == null ? null : SystemAccountCode.valueOf(systemCode),
                uuid(resultSet.getBytes("savings_goal_id")));
    };

    private final JdbcTemplate jdbcTemplate;

    JdbcLedgerWriter(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    LedgerAccount financialAccount(UUID tenantId, UUID financialAccountId) {
        return jdbcTemplate.query(
                        "SELECT " + ACCOUNT_COLUMNS + " FROM ledger_accounts "
                                + "WHERE tenant_id = ? AND financial_account_id = ?",
                        ACCOUNT_MAPPER,
                        bytes(tenantId),
                        bytes(financialAccountId))
                .stream()
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("Financial account is missing its ledger account"));
    }

    LedgerAccount savingsGoalAccount(UUID tenantId, UUID savingsGoalId) {
        return jdbcTemplate.query(
                        "SELECT " + ACCOUNT_COLUMNS + " FROM ledger_accounts "
                                + "WHERE tenant_id = ? AND savings_goal_id = ?",
                        ACCOUNT_MAPPER,
                        bytes(tenantId),
                        bytes(savingsGoalId))
                .stream()
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("Savings goal is missing its ledger account"));
    }

    LedgerAccount systemAccount(UUID tenantId, String currency, SystemAccountCode code, EntrySide normalSide) {
        String select = "SELECT " + ACCOUNT_COLUMNS + " FROM ledger_accounts "
                + "WHERE tenant_id = ? AND system_account_code = ? AND currency = ?";
        List<LedgerAccount> existing =
                jdbcTemplate.query(select, ACCOUNT_MAPPER, bytes(tenantId), code.name(), currency);
        if (!existing.isEmpty()) {
            return existing.get(0);
        }
        jdbcTemplate.update(
                "INSERT INTO ledger_accounts "
                        + "(id, tenant_id, account_class, normal_side, currency, "
                        + "financial_account_id, system_account_code) "
                        + "VALUES (?, ?, NULL, ?, ?, NULL, ?) "
                        + "ON DUPLICATE KEY UPDATE id = id",
                bytes(UUID.randomUUID()),
                bytes(tenantId),
                normalSide.name(),
                currency,
                code.name());
        // A locking read sees a row that another transaction committed after this one took its snapshot.
        return jdbcTemplate.query(select + " FOR UPDATE", ACCOUNT_MAPPER, bytes(tenantId), code.name(), currency)
                .stream()
                .findFirst()
                .orElseThrow(() -> new IllegalStateException(code + " ledger account could not be created"));
    }

    void post(FinancialTransaction draft, LedgerJournal journal, String idempotencyKey, byte[] requestHash) {
        journal.validateForPosting();
        jdbcTemplate.update(
                "INSERT INTO financial_transactions "
                        + "(id, tenant_id, transaction_type, status, description, occurred_at, actor_id, "
                        + "category_id, external_reference, idempotency_key, request_hash, reversal_of_transaction_id) "
                        + "VALUES (?, ?, ?, 'DRAFT', ?, ?, ?, ?, ?, ?, ?, ?)",
                bytes(draft.id()),
                bytes(draft.tenantId()),
                draft.type().name(),
                draft.description(),
                LocalDateTime.ofInstant(draft.occurredAt(), ZoneOffset.UTC),
                bytes(draft.actorId()),
                bytes(draft.categoryId()),
                draft.externalReference(),
                idempotencyKey,
                requestHash,
                bytes(draft.reversalOfTransactionId()));
        int lineNumber = 1;
        for (LedgerEntry entry : journal.entries()) {
            jdbcTemplate.update(
                    "INSERT INTO ledger_entries "
                            + "(id, tenant_id, transaction_id, ledger_account_id, line_number, side, amount, currency) "
                            + "VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                    bytes(UUID.randomUUID()),
                    bytes(draft.tenantId()),
                    bytes(draft.id()),
                    bytes(entry.ledgerAccountId()),
                    lineNumber++,
                    entry.side().name(),
                    entry.amount(),
                    entry.currency());
        }
        int posted = jdbcTemplate.update(
                "UPDATE financial_transactions SET status = 'POSTED', posted_at = CURRENT_TIMESTAMP(6) "
                        + "WHERE tenant_id = ? AND id = ? AND status = 'DRAFT'",
                bytes(draft.tenantId()),
                bytes(draft.id()));
        if (posted != 1) {
            throw new IllegalStateException("Transaction could not be posted");
        }
    }

    void audit(UUID tenantId, UUID actorId, UUID transactionId, String action, String eventData) {
        jdbcTemplate.update(
                "INSERT INTO ledger_audit_events "
                        + "(id, tenant_id, actor_id, transaction_id, action, event_data) "
                        + "VALUES (?, ?, ?, ?, ?, CAST(? AS JSON))",
                bytes(UUID.randomUUID()),
                bytes(tenantId),
                bytes(actorId),
                bytes(transactionId),
                action,
                eventData);
    }

    static byte[] bytes(UUID value) {
        return value == null ? null : ByteBuffer.allocate(16)
                .putLong(value.getMostSignificantBits())
                .putLong(value.getLeastSignificantBits())
                .array();
    }

    static UUID uuid(byte[] value) {
        if (value == null) {
            return null;
        }
        ByteBuffer buffer = ByteBuffer.wrap(value);
        return new UUID(buffer.getLong(), buffer.getLong());
    }
}
