package com.finwatch.providers.application;

import java.time.Instant;

/**
 * What a provider gave FINWATCH in return for the person's approval. It is encrypted before it is stored.
 *
 * @param accessToken what opens the data: a token, or the permanent ID some providers give instead
 * @param refreshToken null when the provider gives none
 * @param expiresAt when the access token ends, or null when the provider does not say
 * @param reference the provider's own name for this authorization, or null. It must not be a secret
 */
public record ProviderGrant(String accessToken, String refreshToken, Instant expiresAt, String reference) {
    @Override
    public String toString() {
        return "ProviderGrant[hidden]";
    }
}
