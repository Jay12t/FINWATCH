package com.finwatch.ledger.infrastructure;

import com.finwatch.account.application.FinancialAccountLedgerProvisioner;
import com.finwatch.account.domain.FinancialAccount;
import com.finwatch.ledger.domain.EntrySide;
import com.finwatch.ledger.domain.FinancialTransaction;
import com.finwatch.ledger.domain.LedgerAccount;
import com.finwatch.ledger.domain.LedgerEntry;
import com.finwatch.ledger.domain.LedgerJournal;
import com.finwatch.ledger.domain.SystemAccountCode;
import com.finwatch.ledger.domain.TransactionStatus;
import com.finwatch.ledger.domain.TransactionType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import static com.finwatch.ledger.infrastructure.JdbcLedgerWriter.bytes;

@Repository
public class JdbcFinancialAccountLedgerProvisioner implements FinancialAccountLedgerProvisioner {
    private final JdbcTemplate jdbcTemplate;
    private final JdbcLedgerWriter ledgerWriter;

    public JdbcFinancialAccountLedgerProvisioner(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
        this.ledgerWriter = new JdbcLedgerWriter(jdbcTemplate);
    }

    @Override
    @Transactional
    public void provisionOpeningBalance(FinancialAccount account, UUID actorId) {
        LedgerAccount accountLedger = ledgerWriter.financialAccount(account.tenantId(), account.id());
        if (account.currentBalance().signum() == 0) {
            ledgerWriter.audit(
                    account.tenantId(),
                    actorId,
                    null,
                    "LEDGER_ACCOUNT_CREATED",
                    "{\"financialAccountId\":\"" + account.id()
                            + "\",\"accountClass\":\"" + account.accountClass()
                            + "\",\"currency\":\"" + account.currency() + "\"}");
            return;
        }

        LedgerAccount equityLedger = ledgerWriter.systemAccount(
                account.tenantId(), account.currency(), SystemAccountCode.OPENING_EQUITY, EntrySide.CREDIT);
        EntrySide accountSide = account.currentBalance().signum() > 0
                ? accountLedger.normalSide()
                : accountLedger.normalSide().opposite();
        BigDecimal amount = account.currentBalance().abs();
        LedgerJournal journal = new LedgerJournal(List.of(
                new LedgerEntry(accountLedger.id(), accountSide, amount, account.currency()),
                new LedgerEntry(equityLedger.id(), accountSide.opposite(), amount, account.currency())));

        FinancialTransaction opening = new FinancialTransaction(
                UUID.randomUUID(),
                account.tenantId(),
                TransactionType.OPENING_BALANCE,
                TransactionStatus.DRAFT,
                "Opening balance for " + account.name(),
                account.createdAt().toInstant(ZoneOffset.UTC),
                null,
                actorId,
                null,
                null,
                null);
        ledgerWriter.post(
                opening,
                journal,
                "opening-balance:" + account.id(),
                sha256("OPENING_BALANCE|" + account.tenantId() + "|" + account.id() + "|"
                        + account.accountClass() + "|" + account.currentBalance().toPlainString()
                        + "|" + account.currency()));
        ledgerWriter.audit(
                account.tenantId(),
                actorId,
                opening.id(),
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

    private static byte[] sha256(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is required by the Java runtime", exception);
        }
    }
}
