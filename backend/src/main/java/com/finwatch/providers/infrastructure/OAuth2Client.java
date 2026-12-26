package com.finwatch.providers.infrastructure;

import com.fasterxml.jackson.databind.JsonNode;
import com.finwatch.providers.application.FinancialDataProvider.AuthorizationAnswer;
import com.finwatch.providers.application.FinancialDataProvider.AuthorizationRequest;
import com.finwatch.providers.application.ProviderException;
import com.finwatch.providers.application.ProviderException.Problem;
import com.finwatch.providers.application.ProviderGrant;
import org.springframework.stereotype.Component;
import org.springframework.web.util.UriComponentsBuilder;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * The OAuth 2.0 authorization code flow with PKCE, for adapters whose provider documents it. Providers that
 * work differently do not use this class.
 */
@Component
public class OAuth2Client {
    private final ProviderSettings settings;
    private final ProviderHttpClient http;

    public OAuth2Client(ProviderSettings settings, ProviderHttpClient http) {
        this.settings = settings;
        this.http = http;
    }

    /** @param scope in the provider's own words */
    public URI authorizationPage(String providerCode, AuthorizationRequest request, String scope) {
        ProviderSettings.Provider provider = provider(providerCode);
        return UriComponentsBuilder.fromUri(provider.authorizationUrl())
                .queryParam("response_type", "code")
                .queryParam("client_id", "{client}")
                .queryParam("redirect_uri", "{return}")
                .queryParam("scope", "{scope}")
                .queryParam("state", "{state}")
                .queryParam("code_challenge", "{challenge}")
                .queryParam("code_challenge_method", "S256")
                .encode()
                .buildAndExpand(provider.clientId(), request.returnTo(), scope, request.state(), request.codeChallenge())
                .toUri();
    }

    public ProviderGrant exchange(String providerCode, AuthorizationAnswer answer) {
        String issuer = provider(providerCode).issuer();
        if (issuer != null && !issuer.equals(answer.issuer())) {
            throw new ProviderException(Problem.REFUSED, "The answer did not come from " + providerCode);
        }
        return token(providerCode, null, Map.of(
                "grant_type", "authorization_code",
                "code", answer.code(),
                "redirect_uri", answer.returnTo().toString(),
                "code_verifier", answer.codeVerifier()));
    }

    public ProviderGrant refresh(String providerCode, ProviderGrant grant) {
        if (grant.refreshToken() == null) {
            throw new ProviderException(Problem.AUTHORIZATION_ENDED, providerCode + " gave no refresh token");
        }
        try {
            return token(providerCode, grant, Map.of(
                    "grant_type", "refresh_token", "refresh_token", grant.refreshToken()));
        } catch (ProviderException exception) {
            // A refused refresh token means the person has to approve again.
            throw exception.problem() == Problem.REFUSED
                    ? new ProviderException(Problem.AUTHORIZATION_ENDED, providerCode + " refused the refresh token")
                    : exception;
        }
    }

    public void revoke(String providerCode, ProviderGrant grant) {
        if (provider(providerCode).revocationUrl() != null) {
            post(providerCode, provider(providerCode).revocationUrl(), Map.of(
                    "token", grant.refreshToken() == null ? grant.accessToken() : grant.refreshToken()));
        }
    }

    private ProviderGrant token(String providerCode, ProviderGrant previous, Map<String, String> form) {
        JsonNode answer = post(providerCode, provider(providerCode).tokenUrl(), form);
        String accessToken = answer.path("access_token").asText("");
        if (accessToken.isEmpty() || !"bearer".equalsIgnoreCase(answer.path("token_type").asText())) {
            throw new ProviderException(Problem.UNUSABLE_ANSWER, providerCode + " sent no usable token");
        }
        // A provider that does not replace the refresh token sends none, and the old one stays good.
        String refreshToken = answer.path("refresh_token").asText(previous == null ? null : previous.refreshToken());
        return new ProviderGrant(
                accessToken,
                refreshToken,
                answer.path("expires_in").canConvertToLong()
                        ? Instant.now().plusSeconds(answer.path("expires_in").asLong()) : null,
                previous == null ? null : previous.reference());
    }

    private JsonNode post(String providerCode, URI address, Map<String, String> fields) {
        ProviderSettings.Provider provider = provider(providerCode);
        String credentials = encode(provider.clientId()) + ":" + encode(provider.clientSecret());
        return http.send(providerCode, HttpRequest.newBuilder(address)
                .header("Authorization", "Basic " + Base64.getEncoder()
                        .encodeToString(credentials.getBytes(StandardCharsets.UTF_8)))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(fields.entrySet().stream()
                        .map(field -> encode(field.getKey()) + "=" + encode(field.getValue()))
                        .collect(Collectors.joining("&")))), false);
    }

    private ProviderSettings.Provider provider(String providerCode) {
        return settings.find(providerCode).orElseThrow(() ->
                new ProviderException(Problem.UNAVAILABLE, providerCode + " is not configured"));
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
