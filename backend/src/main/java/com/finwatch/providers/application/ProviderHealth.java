package com.finwatch.providers.application;

public interface ProviderHealth {
    /** False for a short time after a provider has failed several times in a row. */
    boolean isAnswering(String providerCode);
}
