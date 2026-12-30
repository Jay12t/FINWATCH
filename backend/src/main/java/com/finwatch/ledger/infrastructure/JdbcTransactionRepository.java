package com.finwatch.ledger.infrastructure;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.finwatch.account.domain.AccountStatus;
import com.finwatch.ledger.application.TransactionRepository;
import com.finwatch.ledger.application.TransactionView;
import com.finwatch.ledger.application.TransferView;
import com.finwatch.ledger.domain.EntrySide;
import com.finwatch.ledger.domain.FinancialTransaction;
import com.finwatch.ledger.domain.LedgerAccount;
import com.finwatch.ledger.domain.LedgerEntry;
import com.finwatch.ledger.domain.LedgerJournal;
import com.finwatch.ledger.domain.SystemAccountCode;
import com.finwatch.ledger.domain.TransactionType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static com.finwatch.ledger.infrastructure.JdbcLedgerWriter.bytes;
import static com.finwatch.ledger.infrastructure.JdbcLedgerWriter.uuid;

@Repository
public class JdbcTransactionRepository implements TransactionRepository {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String POSTED_ON_ACCOUNT =
            " FROM financial_transactions transaction_record "
                    + "JOIN ledger_entries entry ON entry.tenant_id = transaction_record.tenant_id "
                    + "AND entry.transaction_id = transaction_record.id "
                    + "JOIN ledger_accounts ledger ON ledger.tenant_id = entry.tenant_id "
                    + "AND ledger.id = entry.ledger_account_id "
                    + "JOIN financial_accounts account ON account.tenant_id = ledger.tenant_id "
                    + "AND account.id = ledger.financial_account_id "
                    + "LEFT JOIN transaction_categories category "
                    + "ON category.tenant_id = transaction_record.tenant_id "
                    + "AND category.id = transaction_record.category_id "
                    + "LEFT JOIN financial_transactions reversal "
                    + "ON reversal.tenant_id = transaction_record.tenant_id "
                    + "AND reversal.reversal_of_transaction_id = transaction_record.id "
                    + "AND reversal.status = 'POSTED' "
                    + "WHERE transaction_record.tenant_id = ? AND transaction_record.status = 'POSTED'";
    private static final String SELECT_VIEW =
            "SELECT transaction_record.id, transaction_record.transaction_type, transaction_record.description, "
                    + "transaction_record.occurred_at, transaction_record.posted_at, "
                    + "transaction_record.reversal_of_transaction_id, reversal.id AS reversed_by_id, "
                    + "entry.side, entry.amount, entry.currency, "
                    + "account.id AS account_id, account.name AS account_name, account.status AS account_status, "
                    + "category.id AS category_id, category.name AS category_name"
                    + POSTED_ON_ACCOUNT;

    /** Needs a financial account on both sides, which leaves out savings contributions and withdrawals. */
    private static final String TRANSFERS =
            " FROM financial_transactions transaction_record "
                    + side("credit_entry", "source_ledger", "source_account", "CREDIT")
                    + side("debit_entry", "destination_ledger", "destination_account", "DEBIT")
                    + "WHERE transaction_record.tenant_id = ? AND transaction_record.status = 'POSTED' "
                    + "AND transaction_record.transaction_type = 'TRANSFER'";
    private static final String SELECT_TRANSFER =
            "SELECT transaction_record.id, transaction_record.description, transaction_record.external_reference, "
                    + "transaction_record.occurred_at, transaction_record.posted_at, "
                    + "credit_entry.amount, credit_entry.currency, "
                    + "source_account.id AS source_id, source_account.name AS source_name, "
                    + "destination_account.id AS destination_id, destination_account.name AS destination_name";

    private static String side(String entry, String ledger, String account, String side) {
        return "JOIN ledger_entries " + entry + " ON " + entry + ".tenant_id = transaction_record.tenant_id "
                + "AND " + entry + ".transaction_id = transaction_record.id AND " + entry + ".side = '" + side + "' "
                + "JOIN ledger_accounts " + ledger + " ON " + ledger + ".tenant_id = " + entry + ".tenant_id "
                + "AND " + ledger + ".id = " + entry + ".ledger_account_id "
                + "JOIN financial_accounts " + account + " ON " + account + ".tenant_id = " + ledger + ".tenant_id "
                + "AND " + account + ".id = " + ledger + ".financial_account_id ";
    }

    private final JdbcTemplate jdbcTemplate;
    private final JdbcLedgerWriter ledgerWriter;

    public JdbcTransactionRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
        this.ledgerWriter = new JdbcLedgerWriter(jdbcTemplate);
    }

    @Override
    public Optional<StoredRequest> findByIdempotencyKey(UUID tenantId, String idempotencyKey) {
        return jdbcTemplate.query(
                        "SELECT id, request_hash FROM financial_transactions "
                                + "WHERE tenant_id = ? AND idempotency_key = ?",
                        (resultSet, rowNum) -> new StoredRequest(
                                uuid(resultSet.getBytes("id")), resultSet.getBytes("request_hash")),
                        bytes(tenantId),
                        idempotencyKey)
                .stream()
                .findFirst();
    }

    @Override
    public LedgerAccount financialLedgerAccount(UUID tenantId, UUID financialAccountId) {
        return ledgerWriter.financialAccount(tenantId, financialAccountId);
    }

    @Override
    public LedgerAccount systemLedgerAccount(UUID tenantId, String currency, SystemAccountCode code) {
        EntrySide normalSide = code == SystemAccountCode.EXPENSE ? EntrySide.DEBIT : EntrySide.CREDIT;
        return ledgerWriter.systemAccount(tenantId, currency, code, normalSide);
    }

    @Override
    public LedgerAccount savingsGoalLedgerAccount(UUID tenantId, UUID savingsGoalId) {
        return ledgerWriter.savingsGoalAccount(tenantId, savingsGoalId);
    }

    @Override
    public LedgerJournal findJournal(UUID tenantId, UUID transactionId) {
        return new LedgerJournal(jdbcTemplate.query(
                "SELECT ledger_account_id, side, amount, currency FROM ledger_entries "
                        + "WHERE tenant_id = ? AND transaction_id = ? ORDER BY line_number",
                (resultSet, rowNum) -> new LedgerEntry(
                        uuid(resultSet.getBytes("ledger_account_id")),
                        EntrySide.valueOf(resultSet.getString("side")),
                        resultSet.getBigDecimal("amount"),
                        resultSet.getString("currency")),
                bytes(tenantId),
                bytes(transactionId)));
    }

    @Override
    public void post(
            FinancialTransaction draft,
            LedgerJournal journal,
            List<UUID> financialAccountIds,
            String idempotencyKey,
            byte[] requestHash) {
        ledgerWriter.post(draft, journal, idempotencyKey, requestHash);
        LedgerEntry entry = journal.entries().get(0);
        boolean reversal = draft.reversalOfTransactionId() != null;
        ledgerWriter.audit(
                draft.tenantId(),
                draft.actorId(),
                draft.id(),
                reversal ? "TRANSACTION_REVERSED" : "TRANSACTION_POSTED",
                "{\"type\":\"" + draft.type()
                        + "\",\"financialAccountId\":\"" + financialAccountIds.get(0)
                        + (financialAccountIds.size() > 1
                                ? "\",\"destinationAccountId\":\"" + financialAccountIds.get(1) : "")
                        + "\",\"amount\":\"" + entry.amount().toPlainString()
                        + "\",\"currency\":\"" + entry.currency() + "\""
                        + (reversal ? ",\"reversalOf\":\"" + draft.reversalOfTransactionId() + "\"" : "")
                        + "}");
    }

    @Override
    public void audit(UUID tenantId, UUID actorId, String action, Map<String, String> details) {
        try {
            ledgerWriter.audit(tenantId, actorId, null, action, JSON.writeValueAsString(details));
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Audit details could not be written", exception);
        }
    }

    @Override
    public Optional<TransferView> findTransfer(UUID tenantId, UUID transferId) {
        return jdbcTemplate.query(
                        SELECT_TRANSFER + TRANSFERS + " AND transaction_record.id = ?",
                        JdbcTransactionRepository::mapTransfer,
                        bytes(tenantId),
                        bytes(transferId))
                .stream()
                .findFirst();
    }

    @Override
    public List<TransferView> findTransfers(UUID tenantId, int limit, long offset) {
        return jdbcTemplate.query(
                SELECT_TRANSFER + TRANSFERS
                        + " ORDER BY DATE(transaction_record.occurred_at) DESC, "
                        + "transaction_record.created_at DESC, transaction_record.id LIMIT ? OFFSET ?",
                JdbcTransactionRepository::mapTransfer,
                bytes(tenantId),
                limit,
                offset);
    }

    @Override
    public long countTransfers(UUID tenantId) {
        Long count = jdbcTemplate.queryForObject("SELECT COUNT(*)" + TRANSFERS, Long.class, bytes(tenantId));
        return count == null ? 0 : count;
    }

    private static TransferView mapTransfer(ResultSet resultSet, int rowNum) throws SQLException {
        return new TransferView(
                uuid(resultSet.getBytes("id")),
                uuid(resultSet.getBytes("source_id")),
                resultSet.getString("source_name"),
                uuid(resultSet.getBytes("destination_id")),
                resultSet.getString("destination_name"),
                resultSet.getBigDecimal("amount"),
                resultSet.getString("currency"),
                resultSet.getString("description"),
                resultSet.getString("external_reference"),
                resultSet.getObject("occurred_at", LocalDateTime.class).toLocalDate(),
                resultSet.getTimestamp("posted_at").toLocalDateTime());
    }

    @Override
    public Optional<TransactionView> findView(UUID tenantId, UUID transactionId) {
        return jdbcTemplate.query(
                        SELECT_VIEW + " AND transaction_record.id = ? ORDER BY entry.side",
                        JdbcTransactionRepository::mapView,
                        bytes(tenantId),
                        bytes(transactionId))
                .stream()
                .findFirst();
    }

    @Override
    public List<TransactionView> findHistory(
            UUID tenantId, HistoryFilter filter, int limit, long offset) {
        List<Object> parameters = new ArrayList<>();
        String conditions = conditions(tenantId, filter, parameters);
        parameters.add(limit);
        parameters.add(offset);
        return jdbcTemplate.query(
                SELECT_VIEW + conditions
                        + " ORDER BY DATE(transaction_record.occurred_at) DESC, "
                        + "transaction_record.created_at DESC, transaction_record.id, entry.side LIMIT ? OFFSET ?",
                JdbcTransactionRepository::mapView,
                parameters.toArray());
    }

    @Override
    public long countHistory(UUID tenantId, HistoryFilter filter) {
        List<Object> parameters = new ArrayList<>();
        String conditions = conditions(tenantId, filter, parameters);
        Long count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*)" + POSTED_ON_ACCOUNT + conditions, Long.class, parameters.toArray());
        return count == null ? 0 : count;
    }

    private static String conditions(UUID tenantId, HistoryFilter filter, List<Object> parameters) {
        StringBuilder conditions = new StringBuilder(" AND " + CountedFlowsSql.notRemoved("transaction_record"));
        parameters.add(bytes(tenantId));
        if (filter.accountId() != null) {
            conditions.append(" AND account.id = ?");
            parameters.add(bytes(filter.accountId()));
        }
        if (filter.type() != null) {
            conditions.append(" AND transaction_record.transaction_type = ?");
            parameters.add(filter.type().name());
        }
        if (filter.from() != null) {
            conditions.append(" AND transaction_record.occurred_at >= ?");
            parameters.add(filter.from());
        }
        if (filter.to() != null) {
            conditions.append(" AND transaction_record.occurred_at < ?");
            parameters.add(filter.to().plusDays(1));
        }
        if (filter.trackedOnly()) {
            conditions.append(" AND " + CountedFlowsSql.TRACKED_ACCOUNT);
        }
        return conditions.toString();
    }

    private static TransactionView mapView(ResultSet resultSet, int rowNum) throws SQLException {
        return new TransactionView(
                uuid(resultSet.getBytes("id")),
                TransactionType.valueOf(resultSet.getString("transaction_type")),
                resultSet.getString("description"),
                EntrySide.valueOf(resultSet.getString("side")),
                resultSet.getBigDecimal("amount"),
                resultSet.getString("currency"),
                uuid(resultSet.getBytes("account_id")),
                resultSet.getString("account_name"),
                AccountStatus.valueOf(resultSet.getString("account_status")),
                uuid(resultSet.getBytes("category_id")),
                resultSet.getString("category_name"),
                resultSet.getObject("occurred_at", LocalDateTime.class).toLocalDate(),
                resultSet.getTimestamp("posted_at").toLocalDateTime(),
                uuid(resultSet.getBytes("reversal_of_transaction_id")),
                uuid(resultSet.getBytes("reversed_by_id")));
    }
}
