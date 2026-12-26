package com.finwatch.providers.application;

/** An adapter for one contracted provider. None exists yet. */
public interface IntegrationProvider {
    /** The same code as the provider's row in {@code integration_providers}. */
    String code();
}
