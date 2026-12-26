package com.finwatch.consent.domain;

import java.time.Period;
import java.util.Collection;
import java.util.EnumSet;
import java.util.Set;

/**
 * Why a provider may be used. Purposes never overlap: verifying who someone is gives no access to
 * their finances. No purpose allows money to be moved.
 */
public enum ConsentPurpose {
    IDENTITY_VERIFICATION(Period.ofDays(7), EnumSet.of(ConsentScope.VERIFY_IDENTITY)),
    FINANCIAL_DATA_ACCESS(Period.ofDays(90), EnumSet.of(
            ConsentScope.READ_ACCOUNTS, ConsentScope.READ_BALANCES, ConsentScope.READ_TRANSACTIONS));

    private final Period lifetime;
    private final Set<ConsentScope> scopes;

    ConsentPurpose(Period lifetime, Set<ConsentScope> scopes) {
        this.lifetime = lifetime;
        this.scopes = Set.copyOf(scopes);
    }

    public int lifetimeDays() {
        return lifetime.getDays();
    }

    public Set<ConsentScope> scopes() {
        return scopes;
    }

    public boolean allows(Collection<ConsentScope> requested) {
        return !requested.isEmpty() && scopes.containsAll(requested);
    }
}
