package com.finwatch.ledger.domain;

import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;

public record LedgerJournal(List<LedgerEntry> entries) {
    public LedgerJournal {
        Objects.requireNonNull(entries, "entries are required");
        entries = List.copyOf(entries);
    }

    public String validateForPosting() {
        if (entries.size() < 2) {
            throw new IllegalArgumentException("A posted journal requires at least two entries");
        }
        String currency = entries.get(0).currency();
        BigDecimal debits = BigDecimal.ZERO;
        BigDecimal credits = BigDecimal.ZERO;
        for (LedgerEntry entry : entries) {
            if (!currency.equals(entry.currency())) {
                throw new IllegalArgumentException("Cross-currency journals are not supported");
            }
            if (entry.side() == EntrySide.DEBIT) {
                debits = debits.add(entry.amount());
            } else {
                credits = credits.add(entry.amount());
            }
        }
        if (debits.compareTo(credits) != 0) {
            throw new IllegalArgumentException("Journal debits must equal credits");
        }
        return currency;
    }
}
