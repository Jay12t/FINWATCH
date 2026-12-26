package com.finwatch.ledger.infrastructure;

import com.finwatch.ledger.application.TransactionCategoryRepository;
import com.finwatch.ledger.domain.TransactionCategory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static com.finwatch.ledger.infrastructure.JdbcLedgerWriter.bytes;
import static com.finwatch.ledger.infrastructure.JdbcLedgerWriter.uuid;

@Repository
public class JdbcTransactionCategoryRepository implements TransactionCategoryRepository {
    private static final String SELECT =
            "SELECT id, tenant_id, name, kind, status FROM transaction_categories WHERE tenant_id = ?";
    private static final RowMapper<TransactionCategory> MAPPER = (resultSet, rowNum) -> new TransactionCategory(
            uuid(resultSet.getBytes("id")),
            uuid(resultSet.getBytes("tenant_id")),
            resultSet.getString("name"),
            TransactionCategory.Kind.valueOf(resultSet.getString("kind")),
            TransactionCategory.Status.valueOf(resultSet.getString("status")));

    private final JdbcTemplate jdbcTemplate;

    public JdbcTransactionCategoryRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public List<TransactionCategory> findActive(UUID tenantId) {
        return jdbcTemplate.query(SELECT + " AND status = 'ACTIVE' ORDER BY kind, name", MAPPER, bytes(tenantId));
    }

    @Override
    public Optional<TransactionCategory> findById(UUID tenantId, UUID categoryId) {
        return jdbcTemplate.query(SELECT + " AND id = ?", MAPPER, bytes(tenantId), bytes(categoryId))
                .stream()
                .findFirst();
    }

    @Override
    public Optional<TransactionCategory> findByKindAndName(
            UUID tenantId, TransactionCategory.Kind kind, String name) {
        return jdbcTemplate.query(SELECT + " AND kind = ? AND name = ?", MAPPER, bytes(tenantId), kind.name(), name)
                .stream()
                .findFirst();
    }

    @Override
    public void create(TransactionCategory category) {
        jdbcTemplate.update(
                "INSERT INTO transaction_categories (id, tenant_id, name, kind, status) VALUES (?, ?, ?, ?, ?)",
                bytes(category.id()),
                bytes(category.tenantId()),
                category.name(),
                category.kind().name(),
                category.status().name());
    }

    @Override
    public void changeStatus(UUID tenantId, UUID categoryId, TransactionCategory.Status status) {
        jdbcTemplate.update(
                "UPDATE transaction_categories SET status = ? WHERE tenant_id = ? AND id = ?",
                status.name(),
                bytes(tenantId),
                bytes(categoryId));
    }
}
