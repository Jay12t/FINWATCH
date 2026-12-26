package com.finwatch.consent.domain;

/** The single things a consent can allow. Each belongs to exactly one {@link ConsentPurpose}. */
public enum ConsentScope {
    VERIFY_IDENTITY,
    READ_ACCOUNTS,
    READ_BALANCES,
    READ_TRANSACTIONS
}
