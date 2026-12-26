package com.finwatch.investment.application;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

public interface HoldingRepository {
    List<Holding> findAll(UUID tenantId);

    /** False when this investment is already recorded. */
    boolean create(Holding holding);

    boolean update(UUID tenantId, UUID id, BigDecimal quantity, BigDecimal amountPaid);

    boolean delete(UUID tenantId, UUID id);
}
