package com.finwatch.ledger.infrastructure;

import com.finwatch.ledger.application.StatementImportRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static com.finwatch.ledger.infrastructure.JdbcLedgerWriter.bytes;
import static com.finwatch.ledger.infrastructure.JdbcLedgerWriter.uuid;

/**
 * An import is known by its audit event. The account stays locked while one is recorded, so its records are
 * those made on that account since the import before it. This works for old imports without storing anything new.
 */
@Repository
class JdbcStatementImportRepository implements StatementImportRepository {
    private static final String ACCOUNT_ID = "JSON_UNQUOTE(JSON_EXTRACT(event_data, '$.financialAccountId'))";
    private static final String IS_IMPORT =
            "tenant_id = ? AND transaction_id IS NULL AND action = 'STATEMENT_IMPORTED'";
    private static final String IS_LINE = "record.idempotency_key LIKE 'statement:%'";
    /** Parameters: the tenant, twice. */
    private static final String RECORDS =
            "WITH imports AS (SELECT id, created_at, UUID_TO_BIN(" + ACCOUNT_ID + ") AS account_id, "
                    + "LAG(created_at) OVER (PARTITION BY " + ACCOUNT_ID + " ORDER BY created_at) AS previous_at "
                    + "FROM ledger_audit_events WHERE " + IS_IMPORT + "), "
                    + "records AS (SELECT imports.id AS import_id, imports.created_at AS imported_at, "
                    + "imports.account_id, record.id, record.occurred_at, record.created_at, "
                    + IS_LINE + " AS is_line, "
                    + "MIN(IF(" + IS_LINE + ", record.created_at, NULL)) OVER (PARTITION BY imports.id) AS first_line_at, "
                    + "IF(entry.side = ledger.normal_side, entry.amount, -entry.amount) AS effect, "
                    + "EXISTS (SELECT 1 FROM financial_transactions reversal WHERE reversal.tenant_id = record.tenant_id "
                    + "AND reversal.reversal_of_transaction_id = record.id) AS is_reversed, "
                    + "EXISTS (SELECT 1 FROM external_transactions line WHERE line.tenant_id = record.tenant_id "
                    + "AND line.transaction_id = record.id) AS is_claimed "
                    + "FROM imports "
                    + "JOIN ledger_accounts ledger ON ledger.tenant_id = ? "
                    + "AND ledger.financial_account_id = imports.account_id "
                    + "JOIN ledger_entries entry ON entry.tenant_id = ledger.tenant_id "
                    + "AND entry.ledger_account_id = ledger.id "
                    + "JOIN financial_transactions record ON record.tenant_id = entry.tenant_id "
                    + "AND record.id = entry.transaction_id AND record.status = 'POSTED' "
                    + "AND (" + IS_LINE + " OR record.idempotency_key LIKE 'statement-balance:%') "
                    + "AND record.created_at <= imports.created_at "
                    + "AND (imports.previous_at IS NULL OR record.created_at > imports.previous_at)) ";
    /** A correction made before the first line belongs to a transfer between connected accounts. */
    private static final String STILL_COUNTS =
            "records.is_reversed = FALSE AND (records.is_line OR records.created_at > records.first_line_at) ";

    private final JdbcTemplate jdbcTemplate;

    JdbcStatementImportRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public List<StatementImport> findRemovable(UUID tenantId) {
        return jdbcTemplate.query(
                RECORDS + "SELECT records.import_id, account.id AS account_id, account.name, account.currency, "
                        + "account.status = 'ARCHIVED' AS account_removed, "
                        + "DATE(records.imported_at) AS imported_on, SUM(records.is_line) AS line_count, "
                        + "DATE(MIN(IF(records.is_line, records.occurred_at, NULL))) AS first_day, "
                        + "DATE(MAX(IF(records.is_line, records.occurred_at, NULL))) AS last_day, "
                        + "account.current_balance, account.current_balance - SUM(records.effect) AS balance_after "
                        + "FROM records JOIN financial_accounts account ON account.tenant_id = ? "
                        + "AND account.id = records.account_id "
                        + "WHERE " + STILL_COUNTS
                        + "GROUP BY records.import_id, records.imported_at, account.id, account.name, account.currency, "
                        + "account.status, account.current_balance "
                        + "HAVING line_count > 0 AND MAX(records.is_claimed) = 0 "
                        + "ORDER BY records.imported_at DESC",
                (resultSet, rowNum) -> new StatementImport(
                        uuid(resultSet.getBytes("import_id")),
                        uuid(resultSet.getBytes("account_id")),
                        resultSet.getString("name"),
                        resultSet.getBoolean("account_removed"),
                        resultSet.getString("currency"),
                        resultSet.getObject("imported_on", LocalDate.class),
                        resultSet.getInt("line_count"),
                        resultSet.getObject("first_day", LocalDate.class),
                        resultSet.getObject("last_day", LocalDate.class),
                        resultSet.getBigDecimal("current_balance"),
                        resultSet.getBigDecimal("balance_after")),
                bytes(tenantId), bytes(tenantId), bytes(tenantId));
    }

    @Override
    public Optional<UUID> findAccountId(UUID tenantId, UUID importId) {
        return jdbcTemplate.query(
                        "SELECT " + ACCOUNT_ID + " FROM ledger_audit_events WHERE " + IS_IMPORT + " AND id = ?",
                        (resultSet, rowNum) -> UUID.fromString(resultSet.getString(1)),
                        bytes(tenantId), bytes(importId))
                .stream()
                .findFirst();
    }

    @Override
    public List<ImportedRecord> findRecords(UUID tenantId, UUID importId) {
        return jdbcTemplate.query(
                RECORDS + "SELECT records.id, records.is_line, records.is_claimed FROM records "
                        + "WHERE records.import_id = ? AND " + STILL_COUNTS + "ORDER BY records.created_at",
                (resultSet, rowNum) -> new ImportedRecord(
                        uuid(resultSet.getBytes("id")),
                        resultSet.getBoolean("is_line"),
                        resultSet.getBoolean("is_claimed")),
                bytes(tenantId), bytes(tenantId), bytes(importId));
    }

    @Override
    public boolean isRemoved(UUID tenantId, UUID transactionId) {
        return Boolean.TRUE.equals(jdbcTemplate.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM financial_transactions WHERE tenant_id = ? "
                        + "AND reversal_of_transaction_id = ? AND idempotency_key LIKE '" + CountedFlowsSql.REMOVAL_KEYS + "')",
                Boolean.class, bytes(tenantId), bytes(transactionId)));
    }
}
