package com.finwatch.providers.infrastructure;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.net.URI;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

/** Addresses and credentials for each contracted provider, by provider code. Empty until one exists. */
@ConfigurationProperties("finwatch")
public record ProviderSettings(Map<String, Provider> providers) {
    public ProviderSettings {
        providers = providers == null ? Map.of() : Map.copyOf(providers);
    }

    public Optional<Provider> find(String code) {
        return Optional.ofNullable(providers.get(code));
    }

    /**
     * @param issuer checked against the answer from the authorization page, when it is set
     * @param requestsPerMinute the limit the provider allows
     */
    public record Provider(
            URI apiUrl,
            URI authorizationUrl,
            URI tokenUrl,
            URI revocationUrl,
            String issuer,
            String clientId,
            String clientSecret,
            String notificationSecret,
            Integer requestsPerMinute) {

        /** FINWATCH sends a provider's requests nowhere else, whatever address an answer contains. */
        boolean allows(URI address) {
            return Stream.of(apiUrl, tokenUrl, revocationUrl).anyMatch(known -> known != null
                    && known.getScheme().equals(address.getScheme())
                    && known.getHost().equalsIgnoreCase(address.getHost())
                    && known.getPort() == address.getPort())
                    && ("https".equals(address.getScheme()) || isThisComputer(address));
        }

        static boolean isThisComputer(URI address) {
            return "127.0.0.1".equals(address.getHost()) || "localhost".equals(address.getHost());
        }

        @Override
        public String toString() {
            return "Provider[" + apiUrl + "]";
        }
    }
}
