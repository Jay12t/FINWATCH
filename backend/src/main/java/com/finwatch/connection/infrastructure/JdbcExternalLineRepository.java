package com.finwatch.connection.infrastructure;

import com.finwatch.connection.domain.ExternalLine;
import com.finwatch.connection.domain.ExternalLine.ReviewReason;
import com.finwatch.connection.domain.ExternalLine.Status;
import com.finwatch.connection.domain.ProviderConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static com.finwatch.identity.infrastructure.JdbcIdentityRepository.bytes;

/** What institutions reported. Every method is limited to one workspace. */
@Repository
@Transactional
public class JdbcExternalLineRepository {
    private static final String OPEN_CONNECTION =
            "JOIN provider_connections link ON link.tenant_id = line.tenant_id AND link.id = line.connection_id "
                    + "AND link.status <> 'DISCONNECTED' ";
    private static final String NOT_SAVINGS =
            "NOT EXISTS (SELECT 1 FROM ledger_entries goal_entry JOIN ledger_accounts goal "
                    + "ON goal.tenant_id = goal_entry.tenant_id AND goal.id = goal_entry.ledger_account_id "
                    + "WHERE goal_entry.tenant_id = record.tenant_id AND goal_entry.transaction_id = record.id "
                    + "AND goal.savings_goal_id IS NOT NULL)";

    private final JdbcTemplate jdbcTemplate;

    JdbcExternalLineRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public List<ExternalLine> findSince(UUID tenantId, UUID accountId, LocalDate from) {
        return jdbcTemplate.query("SELECT line.* FROM external_transactions line WHERE line.tenant_id = ? "
                        + "AND line.financial_account_id = ? AND line.occurred_on >= ?",
                (rs, rowNum) -> line(rs), bytes(tenantId), bytes(accountId), from);
    }

    public Optional<ExternalLine> findBySource(UUID tenantId, UUID accountId, String source) {
        return jdbcTemplate.query("SELECT line.* FROM external_transactions line WHERE line.tenant_id = ? "
                        + "AND line.financial_account_id = ? AND line.source_hash = ?",
                (rs, rowNum) -> line(rs), bytes(tenantId), bytes(accountId), HexFormat.of().parseHex(source))
                .stream().findFirst();
    }

    /** Final lines of active accounts that nothing has been done with, oldest first. */
    public List<ExternalLine> findUnmatched(UUID tenantId, UUID userId) {
        return jdbcTemplate.query("SELECT line.* FROM external_transactions line " + OPEN_CONNECTION
                        + "JOIN financial_accounts account ON account.tenant_id = line.tenant_id "
                        + "AND account.id = line.financial_account_id AND account.status = 'ACTIVE' "
                        + "WHERE line.tenant_id = ? AND link.user_id = ? AND line.status = 'NEW' "
                        + "AND line.review_reason IS NULL ORDER BY line.occurred_on, line.first_seen_at, line.id",
                (rs, rowNum) -> line(rs), bytes(tenantId), bytes(userId));
    }

    /** Lines already recorded as income or an expense, which a new line may belong with. */
    public List<ExternalLine> findPosted(UUID tenantId, UUID userId, LocalDate from, LocalDate to) {
        return jdbcTemplate.query("SELECT line.* FROM external_transactions line " + OPEN_CONNECTION
                        + "JOIN financial_accounts account ON account.tenant_id = line.tenant_id "
                        + "AND account.id = line.financial_account_id AND account.status = 'ACTIVE' "
                        + "WHERE line.tenant_id = ? AND link.user_id = ? AND line.status = 'POSTED' "
                        + "AND line.review_reason IS NULL AND line.occurred_on BETWEEN ? AND ? "
                        + "AND NOT EXISTS (SELECT 1 FROM financial_transactions reversal "
                        + "WHERE reversal.tenant_id = line.tenant_id "
                        + "AND reversal.reversal_of_transaction_id = line.transaction_id) ORDER BY line.occurred_on, line.id",
                (rs, rowNum) -> line(rs), bytes(tenantId), bytes(userId), from, to);
    }

    public List<ExternalLine> findForReview(UUID tenantId, UUID userId) {
        return jdbcTemplate.query("SELECT line.* FROM external_transactions line " + OPEN_CONNECTION
                        + "WHERE line.tenant_id = ? AND link.user_id = ? AND line.review_reason IS NOT NULL "
                        + "ORDER BY line.occurred_on DESC, line.id LIMIT 200",
                (rs, rowNum) -> line(rs), bytes(tenantId), bytes(userId));
    }

    public Optional<ExternalLine> find(UUID tenantId, UUID userId, UUID id) {
        return jdbcTemplate.query("SELECT line.* FROM external_transactions line " + OPEN_CONNECTION
                        + "WHERE line.tenant_id = ? AND link.user_id = ? AND line.id = ?",
                (rs, rowNum) -> line(rs), bytes(tenantId), bytes(userId), bytes(id)).stream().findFirst();
    }

    /**
     * The person's records on an account that no line of a connected institution stands for yet. Savings are
     * left out, because moving money to a goal happens only inside FINWATCH.
     */
    public List<Recorded> findUnclaimed(UUID tenantId, UUID accountId, LocalDate from, LocalDate to) {
        return jdbcTemplate.query("SELECT record.id, DATE(record.occurred_at) AS day, "
                        + "IF(entry.side = 'DEBIT', entry.amount, -entry.amount) AS amount "
                        + "FROM financial_transactions record "
                        + "JOIN ledger_entries entry ON entry.tenant_id = record.tenant_id "
                        + "AND entry.transaction_id = record.id "
                        + "JOIN ledger_accounts ledger ON ledger.tenant_id = entry.tenant_id "
                        + "AND ledger.id = entry.ledger_account_id AND ledger.financial_account_id = ? "
                        + "WHERE record.tenant_id = ? AND record.status = 'POSTED' "
                        + "AND record.transaction_type IN ('INCOME', 'EXPENSE', 'TRANSFER') "
                        + "AND record.occurred_at >= ? AND record.occurred_at < ? "
                        + "AND NOT EXISTS (SELECT 1 FROM financial_transactions reversal "
                        + "WHERE reversal.tenant_id = record.tenant_id AND reversal.reversal_of_transaction_id = record.id) "
                        + "AND NOT EXISTS (SELECT 1 FROM external_transactions line " + OPEN_CONNECTION
                        + "WHERE line.tenant_id = record.tenant_id AND line.transaction_id = record.id "
                        + "AND line.financial_account_id = ledger.financial_account_id) AND " + NOT_SAVINGS
                        + " ORDER BY record.occurred_at, record.id",
                (rs, rowNum) -> new Recorded(uuid(rs.getBytes("id")), rs.getObject("day", LocalDate.class),
                        rs.getBigDecimal("amount")),
                bytes(accountId), bytes(tenantId), from, to.plusDays(1));
    }

    public void insert(UUID tenantId, ExternalLine line) {
        jdbcTemplate.update("INSERT INTO external_transactions (id, tenant_id, connection_id, financial_account_id, "
                        + "source_hash, amount, currency, occurred_on, description, reference, status, in_opening_balance) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                bytes(line.id()), bytes(tenantId), bytes(line.connectionId()), bytes(line.accountId()),
                HexFormat.of().parseHex(line.source()), line.amount(), line.currency(), line.occurredOn(),
                line.description(), line.reference(), line.status().name(), line.inOpeningBalance());
    }

    public void save(UUID tenantId, ExternalLine line) {
        jdbcTemplate.update("UPDATE external_transactions SET connection_id = ?, source_hash = ?, amount = ?, "
                        + "occurred_on = ?, description = ?, reference = ?, status = ?, in_opening_balance = ?, "
                        + "review_reason = ?, suggested_transaction_id = ?, suggested_line_id = ?, transaction_id = ?, "
                        + "settled_amount = ?, settled_on = ?, revision = ?, kept = ?, last_seen_at = CURRENT_TIMESTAMP(6) "
                        + "WHERE tenant_id = ? AND id = ?",
                bytes(line.connectionId()), HexFormat.of().parseHex(line.source()), line.amount(), line.occurredOn(),
                line.description(), line.reference(), line.status().name(), line.inOpeningBalance(),
                line.reviewReason() == null ? null : line.reviewReason().name(), nullable(line.suggestedTransactionId()),
                nullable(line.suggestedLineId()), nullable(line.transactionId()), line.settledAmount(), line.settledOn(),
                line.revision(), line.kept(), bytes(tenantId), bytes(line.id()));
    }

    public void delete(UUID tenantId, UUID id) {
        jdbcTemplate.update("DELETE FROM external_transactions WHERE tenant_id = ? AND id = ?",
                bytes(tenantId), bytes(id));
    }

    /** Lines that waited for a decision about this one are matched again. */
    public void clearSuggestionsOf(UUID tenantId, UUID lineId) {
        jdbcTemplate.update("UPDATE external_transactions SET review_reason = NULL, suggested_line_id = NULL "
                        + "WHERE tenant_id = ? AND suggested_line_id = ?", bytes(tenantId), bytes(lineId));
    }

    /** After disconnecting, only what prevents a line from being recorded twice is kept. */
    public void forget(ProviderConnection connection) {
        byte[] tenant = bytes(connection.tenantId());
        byte[] id = bytes(connection.id());
        jdbcTemplate.update("UPDATE external_transactions other JOIN external_transactions line "
                + "ON line.tenant_id = other.tenant_id AND line.id = other.suggested_line_id AND line.connection_id = ? "
                + "SET other.review_reason = NULL, other.suggested_line_id = NULL WHERE other.tenant_id = ?", id, tenant);
        jdbcTemplate.update("DELETE FROM external_transactions WHERE tenant_id = ? AND connection_id = ? "
                + "AND status IN ('PENDING', 'NEW', 'REMOVED')", tenant, id);
        jdbcTemplate.update("UPDATE external_transactions SET description = NULL, reference = NULL, "
                + "review_reason = NULL, suggested_transaction_id = NULL, suggested_line_id = NULL "
                + "WHERE tenant_id = ? AND connection_id = ?", tenant, id);
        jdbcTemplate.update("DELETE FROM external_balances WHERE tenant_id = ? AND connection_id = ?", tenant, id);
    }

    /** Called with every read. A balance that did not change is stored once a day. */
    public void addBalance(ProviderConnection connection, UUID accountId, BigDecimal current, BigDecimal available,
            String currency, Instant reportedAt) {
        BigDecimal seconds = BigDecimal.valueOf(reportedAt.getEpochSecond());
        jdbcTemplate.update("INSERT INTO external_balances (id, tenant_id, connection_id, financial_account_id, "
                        + "current_balance, available_balance, currency, reported_at) "
                        + "SELECT ?, ?, ?, ?, ?, ?, ?, FROM_UNIXTIME(?) FROM DUAL WHERE NOT EXISTS (SELECT 1 "
                        + "FROM (SELECT * FROM external_balances WHERE tenant_id = ? AND financial_account_id = ? "
                        + "ORDER BY reported_at DESC LIMIT 1) latest WHERE latest.current_balance = ? "
                        + "AND latest.available_balance <=> ? AND DATE(latest.reported_at) = DATE(FROM_UNIXTIME(?)))",
                bytes(UUID.randomUUID()), bytes(connection.tenantId()), bytes(connection.id()), bytes(accountId),
                current, available, currency, seconds, bytes(connection.tenantId()), bytes(accountId),
                current, available, seconds);
    }

    public void deleteOldRecords() {
        jdbcTemplate.update("DELETE FROM external_balances WHERE reported_at < CURRENT_TIMESTAMP(6) - INTERVAL 13 MONTH");
        jdbcTemplate.update("DELETE FROM external_transactions WHERE status = 'PENDING' "
                + "AND last_seen_at < CURRENT_TIMESTAMP(6) - INTERVAL 30 DAY");
    }

    /** FINWATCH's side of the comparison, for every followed account. */
    public Map<UUID, Position> findPositions(UUID tenantId) {
        Map<UUID, Position> positions = new HashMap<>();
        jdbcTemplate.query("SELECT account.id, account.current_balance, "
                        + "(SELECT COALESCE(SUM(IF(entry.side = 'CREDIT', entry.amount, -entry.amount)), 0) "
                        + "FROM ledger_accounts ledger JOIN ledger_entries entry ON entry.tenant_id = ledger.tenant_id "
                        + "AND entry.ledger_account_id = ledger.id JOIN financial_transactions record "
                        + "ON record.tenant_id = entry.tenant_id AND record.id = entry.transaction_id "
                        + "AND record.status = 'POSTED' WHERE ledger.tenant_id = account.tenant_id "
                        + "AND ledger.financial_account_id = account.id AND record.transaction_type = 'TRANSFER' "
                        + "AND NOT " + NOT_SAVINGS + ") AS set_aside, "
                        + "COALESCE(waiting.reviews, 0) AS reviews, COALESCE(waiting.unrecorded, 0) AS unrecorded, "
                        + "COALESCE(waiting.pending, 0) AS pending "
                        + "FROM financial_accounts account JOIN linked_accounts linked "
                        + "ON linked.tenant_id = account.tenant_id AND linked.financial_account_id = account.id "
                        + "LEFT JOIN (SELECT financial_account_id, SUM(review_reason IS NOT NULL) AS reviews, "
                        + "SUM(CASE WHEN status = 'PENDING' THEN amount ELSE 0 END) AS pending, "
                        + "SUM(CASE WHEN in_opening_balance THEN 0 WHEN status = 'NEW' THEN amount "
                        + "WHEN review_reason = 'CHANGED' THEN amount - settled_amount "
                        + "WHEN review_reason = 'WITHDRAWN' THEN -settled_amount ELSE 0 END) AS unrecorded "
                        + "FROM external_transactions WHERE tenant_id = ? GROUP BY financial_account_id) waiting "
                        + "ON waiting.financial_account_id = account.id WHERE account.tenant_id = ?",
                rs -> {
                    positions.put(uuid(rs.getBytes("id")), new Position(rs.getBigDecimal("current_balance"),
                            rs.getBigDecimal("set_aside"), rs.getInt("reviews"), rs.getBigDecimal("unrecorded"),
                            rs.getBigDecimal("pending")));
                }, bytes(tenantId), bytes(tenantId));
        return positions;
    }

    private static ExternalLine line(ResultSet rs) throws SQLException {
        String reason = rs.getString("review_reason");
        return new ExternalLine(uuid(rs.getBytes("id")), uuid(rs.getBytes("connection_id")),
                uuid(rs.getBytes("financial_account_id")), HexFormat.of().formatHex(rs.getBytes("source_hash")),
                rs.getBigDecimal("amount"), rs.getString("currency"), rs.getObject("occurred_on", LocalDate.class),
                rs.getString("description"), rs.getString("reference"), Status.valueOf(rs.getString("status")),
                rs.getBoolean("in_opening_balance"), reason == null ? null : ReviewReason.valueOf(reason),
                uuid(rs.getBytes("suggested_transaction_id")), uuid(rs.getBytes("suggested_line_id")),
                uuid(rs.getBytes("transaction_id")), rs.getBigDecimal("settled_amount"),
                rs.getObject("settled_on", LocalDate.class), rs.getInt("revision"), rs.getBoolean("kept"));
    }

    private static byte[] nullable(UUID id) {
        return id == null ? null : bytes(id);
    }

    private static UUID uuid(byte[] value) {
        if (value == null) {
            return null;
        }
        ByteBuffer buffer = ByteBuffer.wrap(value);
        return new UUID(buffer.getLong(), buffer.getLong());
    }

    /** @param amount money out is negative */
    public record Recorded(UUID transactionId, LocalDate day, BigDecimal amount) {
    }

    /**
     * @param setAside money in savings goals, which is still at the institution
     * @param unrecorded what the waiting lines would change
     */
    public record Position(
            BigDecimal balance, BigDecimal setAside, int reviews, BigDecimal unrecorded, BigDecimal pending) {
    }
}
