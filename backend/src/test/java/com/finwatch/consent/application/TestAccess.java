package com.finwatch.consent.application;

import com.finwatch.consent.domain.ConsentPurpose;
import com.finwatch.consent.domain.ConsentScope;
import com.finwatch.country.application.InstitutionRef;

import java.util.UUID;

/** Lets a provider be tested without a database. Only test code can do this. */
public final class TestAccess {
    private TestAccess() {
    }

    public static AuthorizedAccess to(String providerCode, ConsentScope scope) {
        return new AuthorizedAccess(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), providerCode,
                new InstitutionRef("GH", "test"), ConsentPurpose.FINANCIAL_DATA_ACCESS, scope);
    }
}
