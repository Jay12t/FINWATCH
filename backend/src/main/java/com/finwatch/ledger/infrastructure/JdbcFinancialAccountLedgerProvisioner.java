package com.finwatch.ledger.infrastructure;

import com.finwatch.account.application.FinancialAccountLedgerProvisioner;
import com.finwatch.account.domain.AccountClass;
import com.finwatch.account.domain.FinancialAccount;
import com.finwatch.ledger.domain.EntrySide;
import com.finwatch.ledger.domain.LedgerEntry;
import com.finwatch.ledger.domain.LedgerJournal;
import com.finwatch.ledger.domain.SystemAccountCode;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Timestamp;
import java.util.List;
import java.util.UUID;

@Repository
public class JdbcFinancialAccountLedgerProvisioner implements FinancialAccountLedgerProvisioner {
    private final JdbcTemplate jdbcTemplate;

    public JdbcFinancialAccountLedgerProvisioner(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    @Transactional
    public void provisionOpeningBalance(FinancialAccount account, UUID actorId) {
        UUID accountLedgerId = jdbcTemplate.queryForObject(
                "SELECT id FROM ledger_accounts WHERE tenant_id = ? AND financial_account_id = ?",
                (resultSet, rowNum) -> uuid(resultSet.getBytes("id")),
                bytes(account.tenantId()),
                bytes(account.id()));
        if (accountLedgerId == null) {
            throw new IllegalStateException("Financial account is missing its ledger account");
        }

        if (account.currentBalance().signum() == 0) {
            insertAuditEvent(
                    account,
                    actorId,
                    null,
                    "LEDGER_ACCOUNT_CREATED",
                    "{\"financialAccountId\":\"" + account.id()
                            + "\",\"accountClass\":\"" + account.accountClass()
                            + "\",\"currency\":\"" + account.currency() + "\"}");
            return;
        }

        ensureSystemAccount(
                account.tenantId(),
                account.currency(),
                SystemAccountCode.OPENING_EQUITY,
                EntrySide.CREDIT);
        UUID equityLedgerId = jdbcTemplate.queryForObject(
                "SELECT id FROM ledger_accounts "
                        + "WHERE tenant_id = ? AND system_account_code = 'OPENING_EQUITY' AND currency = ?",
                (resultSet, rowNum) -> uuid(resultSet.getBytes("id")),
                bytes(account.tenantId()),
                account.currency());
        if (equityLedgerId == null) {
            throw new IllegalStateException("Opening equity ledger account could not be created");
        }

        EntrySide accountSide = account.currentBalance().signum() > 0
                ? normalSide(account.accountClass())
                : opposite(normalSide(account.accountClass()));
        BigDecimal amount = account.currentBalance().abs();
        LedgerJournal journal = new LedgerJournal(List.of(
                new LedgerEntry(accountLedgerId, accountSide, amount, account.currency()),
                new LedgerEntry(equityLedgerId, opposite(accountSide), amount, account.currency())));
        journal.validateForPosting();

        UUID transactionId = UUID.randomUUID();
        String idempotencyKey = "opening-balance:" + account.id();
        byte[] requestHash = sha256(
                "OPENING_BALANCE|" + account.tenantId() + "|" + account.id() + "|"
                        + account.accountClass() + "|" + account.currentBalance().toPlainString()
                        + "|" + account.currency());
        jdbcTemplate.update(
                "INSERT INTO financial_transactions "
                        + "(id, tenant_id, transaction_type, status, description, occurred_at, actor_id, "
                        + "idempotency_key, request_hash) VALUES (?, ?, 'OPENING_BALANCE', 'DRAFT', ?, ?, ?, ?, ?)",
                bytes(transactionId),
                bytes(account.tenantId()),
                "Opening balance for " + account.name(),
                Timestamp.valueOf(account.createdAt()),
                bytes(actorId),
                idempotencyKey,
                requestHash);

        insertEntry(
                account.tenantId(), transactionId, accountLedgerId, 1, accountSide, amount, account.currency());
        insertEntry(
                account.tenantId(), transactionId, equityLedgerId, 2, opposite(accountSide), amount, account.currency());

        jdbcTemplate.update(
                "UPDATE financial_transactions SET status = 'POSTED', posted_at = CURRENT_TIMESTAMP(6) "
                        + "WHERE tenant_id = ? AND id = ? AND status = 'DRAFT'",
                bytes(account.tenantId()),
                bytes(transactionId));
        insertAuditEvent(
                account,
                actorId,
                transactionId,
                "OPENING_BALANCE_CREATED",
                "{\"financialAccountId\":\"" + account.id()
                        + "\",\"balance\":\"" + account.currentBalance().toPlainString()
                        + "\",\"currency\":\"" + account.currency() + "\"}");
    }

    @Override
    @Transactional(readOnly = true)
    public boolean hasPostedEntries(UUID tenantId, UUID financialAccountId) {
        Integer entryCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM ledger_entries entry "
                        + "JOIN financial_transactions transaction_record "
                        + "ON transaction_record.tenant_id = entry.tenant_id "
                        + "AND transaction_record.id = entry.transaction_id "
                        + "JOIN ledger_accounts ledger "
                        + "ON ledger.tenant_id = entry.tenant_id "
                        + "AND ledger.id = entry.ledger_account_id "
                        + "WHERE entry.tenant_id = ? AND ledger.financial_account_id = ? "
                        + "AND transaction_record.status = 'POSTED'",
                Integer.class,
                bytes(tenantId),
                bytes(financialAccountId));
        return entryCount != null && entryCount > 0;
    }

    private void ensureSystemAccount(
            UUID tenantId,
            String currency,
            SystemAccountCode code,
            EntrySide normalSide) {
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
    }

    private void insertEntry(
            UUID tenantId,
            UUID transactionId,
            UUID ledgerAccountId,
            int lineNumber,
            EntrySide side,
            BigDecimal amount,
            String currency) {
        jdbcTemplate.update(
                "INSERT INTO ledger_entries "
                        + "(id, tenant_id, transaction_id, ledger_account_id, line_number, side, amount, currency) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                bytes(UUID.randomUUID()),
                bytes(tenantId),
                bytes(transactionId),
                bytes(ledgerAccountId),
                lineNumber,
                side.name(),
                amount,
                currency);
    }

    private void insertAuditEvent(
            FinancialAccount account,
            UUID actorId,
            UUID transactionId,
            String action,
            String eventData) {
        jdbcTemplate.update(
                "INSERT INTO ledger_audit_events "
                        + "(id, tenant_id, actor_id, transaction_id, action, event_data) "
                        + "VALUES (?, ?, ?, ?, ?, CAST(? AS JSON))",
                bytes(UUID.randomUUID()),
                bytes(account.tenantId()),
                bytes(actorId),
                transactionId == null ? null : bytes(transactionId),
                action,
                eventData);
    }

    private static EntrySide normalSide(AccountClass accountClass) {
        return accountClass == AccountClass.ASSET ? EntrySide.DEBIT : EntrySide.CREDIT;
    }

    private static EntrySide opposite(EntrySide side) {
        return side == EntrySide.DEBIT ? EntrySide.CREDIT : EntrySide.DEBIT;
    }

    private static byte[] sha256(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is required by the Java runtime", exception);
        }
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
