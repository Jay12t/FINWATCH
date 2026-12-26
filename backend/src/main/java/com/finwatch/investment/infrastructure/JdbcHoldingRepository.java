package com.finwatch.investment.infrastructure;

import com.finwatch.investment.application.Holding;
import com.finwatch.investment.application.HoldingRepository;
import com.finwatch.investment.application.InvestmentKind;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.UUID;

import static com.finwatch.identity.infrastructure.JdbcIdentityRepository.bytes;

@Repository
class JdbcHoldingRepository implements HoldingRepository {
    private final JdbcTemplate jdbcTemplate;

    JdbcHoldingRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public List<Holding> findAll(UUID tenantId) {
        return jdbcTemplate.query(
                "SELECT * FROM investment_holdings WHERE tenant_id = ? ORDER BY created_at, id",
                (row, number) -> {
                    ByteBuffer id = ByteBuffer.wrap(row.getBytes("id"));
                    return new Holding(new UUID(id.getLong(), id.getLong()), tenantId,
                            InvestmentKind.valueOf(row.getString("kind")), row.getString("symbol"),
                            row.getString("code"), row.getString("name"), row.getBigDecimal("quantity"),
                            row.getBigDecimal("amount_paid"), row.getString("currency"));
                }, bytes(tenantId));
    }

    @Override
    public boolean create(Holding holding) {
        try {
            jdbcTemplate.update(
                    "INSERT INTO investment_holdings (id, tenant_id, kind, symbol, code, name, quantity, amount_paid, "
                            + "currency) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                    bytes(holding.id()), bytes(holding.tenantId()), holding.kind().name(), holding.symbol(),
                    holding.code(), holding.name(), holding.quantity(), holding.amountPaid(), holding.currency());
            return true;
        } catch (DuplicateKeyException exception) {
            return false;
        }
    }

    @Override
    public boolean update(UUID tenantId, UUID id, BigDecimal quantity, BigDecimal amountPaid) {
        return jdbcTemplate.update(
                "UPDATE investment_holdings SET quantity = ?, amount_paid = ?, updated_at = CURRENT_TIMESTAMP(6) "
                        + "WHERE tenant_id = ? AND id = ?",
                quantity, amountPaid, bytes(tenantId), bytes(id)) == 1;
    }

    @Override
    public boolean delete(UUID tenantId, UUID id) {
        return jdbcTemplate.update("DELETE FROM investment_holdings WHERE tenant_id = ? AND id = ?",
                bytes(tenantId), bytes(id)) == 1;
    }
}
