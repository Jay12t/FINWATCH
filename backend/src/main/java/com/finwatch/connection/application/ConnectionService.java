package com.finwatch.connection.application;

import com.finwatch.connection.domain.ConnectionStatus;
import com.finwatch.connection.domain.LinkedAccount;
import com.finwatch.connection.domain.ProviderConnection;
import com.finwatch.connection.infrastructure.JdbcConnectionRepository;
import com.finwatch.connection.infrastructure.JdbcConnectionRepository.Attempt;
import com.finwatch.consent.application.ConsentService;
import com.finwatch.consent.domain.Consent;
import com.finwatch.consent.domain.ConsentPurpose;
import com.finwatch.consent.domain.ConsentScope;
import com.finwatch.consent.domain.ConsentStatus;
import com.finwatch.country.application.Country.Institution;
import com.finwatch.country.application.Country.IntegrationStatus;
import com.finwatch.country.application.Country.ProviderKind;
import com.finwatch.country.application.Country.Services;
import com.finwatch.country.application.CountryService;
import com.finwatch.identity.application.FinwatchUserPrincipal;
import com.finwatch.identity.application.IdentityService;
import com.finwatch.identity.infrastructure.JdbcIdentityRepository.Residence;
import com.finwatch.providers.application.FinancialDataProvider;
import com.finwatch.providers.application.FinancialDataProvider.AuthorizationAnswer;
import com.finwatch.providers.application.FinancialDataProvider.AuthorizationRequest;
import com.finwatch.providers.application.FinancialDataProvider.ProviderNotification;
import com.finwatch.providers.application.ProviderException;
import com.finwatch.providers.application.ProviderGateway;
import com.finwatch.providers.application.ProviderGrant;
import com.finwatch.providers.application.ProviderHealth;
import com.finwatch.providers.application.TokenVault;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/** Connecting, choosing accounts and disconnecting. The person always signs in at their own institution. */
@Service
public class ConnectionService {
    private static final Logger LOG = LoggerFactory.getLogger(ConnectionService.class);
    private static final int ATTEMPT_MINUTES = 10;
    private static final Duration SHORTEST_WAIT = Duration.ofMinutes(1);
    private static final Set<ConnectionStatus> OPEN =
            EnumSet.complementOf(EnumSet.of(ConnectionStatus.DISCONNECTED));

    private final SecureRandom random = new SecureRandom();
    private final JdbcConnectionRepository connections;
    private final ConnectionGrants grants;
    private final ConnectionSync sync;
    private final ConsentService consents;
    private final ProviderGateway gateway;
    private final ProviderHealth health;
    private final TokenVault vault;
    private final IdentityService identity;
    private final CountryService countries;
    private final TransactionTemplate transaction;
    private final URI returnTo;

    ConnectionService(
            JdbcConnectionRepository connections,
            ConnectionGrants grants,
            ConnectionSync sync,
            ConsentService consents,
            ProviderGateway gateway,
            ProviderHealth health,
            TokenVault vault,
            IdentityService identity,
            CountryService countries,
            Optional<PlatformTransactionManager> transactions,
            @Value("${finwatch.frontend-url}") String frontendUrl) {
        this.connections = connections;
        this.grants = grants;
        this.sync = sync;
        this.consents = consents;
        this.gateway = gateway;
        this.health = health;
        this.vault = vault;
        this.identity = identity;
        this.countries = countries;
        this.transaction = transactions.map(TransactionTemplate::new).orElse(null);
        this.returnTo = URI.create(frontendUrl.replaceAll("/+$", "") + "/accounts/connected");
    }

    /** The institutions in the person's own country, with what FINWATCH can really do with each today. */
    public List<OfferedInstitution> institutions(FinwatchUserPrincipal principal) {
        Services services = services(principal);
        return services.institutions().stream()
                .map(institution -> new OfferedInstitution(
                        institution, statusOf(institution, services),
                        provider(institution).map(FinancialDataProvider::scopes).orElse(Set.of())))
                .toList();
    }

    public List<ConnectionDetails> list(FinwatchUserPrincipal principal) {
        return connections.findOpen(principal.tenantId(), principal.userId()).stream()
                .filter(connection -> connection.status() != ConnectionStatus.PENDING)
                .map(this::details)
                .toList();
    }

    /** Records the consent and returns the institution's own page, where the person signs in and approves. */
    public URI start(
            FinwatchUserPrincipal principal, String institutionCode, Set<ConsentScope> scopes, String policyVersion) {
        Services services = services(principal);
        Institution institution = services.institutions().stream()
                .filter(candidate -> candidate.code().equals(institutionCode))
                .findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Institution not found."));
        if (statusOf(institution, services) != IntegrationStatus.ACTIVE) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "FINWATCH cannot connect to " + institution.name() + " now.");
        }
        if (!scopes.contains(ConsentScope.READ_ACCOUNTS)
                || !provider(institution).orElseThrow().scopes().containsAll(scopes)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Choose account details, and only permissions this institution supports.");
        }

        connections.findOpen(principal.tenantId(), principal.userId()).stream()
                .filter(open -> open.providerCode().equals(institution.providerCode()))
                .forEach(open -> clearOld(principal, open, institutionCode));
        String state = secret();
        String verifier = secret();
        ProviderConnection connection = transaction.execute(status -> {
            ProviderConnection opened = open(principal, services, institution, scopes, policyVersion);
            connections.startAttempt(
                    opened, hash(state), vault.seal(verifier, verifierOwner(opened.id())), ATTEMPT_MINUTES);
            connections.recordEvent(opened, "STARTED", Map.of("scopes", scopes.stream().sorted().toList()));
            return opened;
        });
        try {
            URI page = gateway.readFinancialData(principal, connection.providerCode(), ConsentScope.READ_ACCOUNTS,
                    (provider, access) -> provider.authorizationPage(access, new AuthorizationRequest(
                            institution.providerReference(), scopes, returnTo, state,
                            Base64.getUrlEncoder().withoutPadding().encodeToString(hash(verifier)))));
            if (!"https".equals(page.getScheme()) && !"127.0.0.1".equals(page.getHost())) {
                throw new ProviderException(
                        ProviderException.Problem.UNUSABLE_ANSWER, "The authorization page is not secure");
            }
            return page;
        } catch (ProviderException exception) {
            throw failed(principal, connection, exception);
        }
    }

    /**
     * The person is back from the institution. {@code state} works once, for ten minutes, and only for the
     * person who started.
     */
    public ConnectionDetails finish(FinwatchUserPrincipal principal, String state, String code, String issuer) {
        Attempt attempt = connections.takeAttempt(principal.tenantId(), principal.userId(), hash(state))
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.CONFLICT, "This approval was already used or took too long. Start again."));
        ProviderConnection connection = owned(principal, attempt.connectionId());
        if (code == null || code.isBlank()) {
            connections.recordEvent(connection, "REFUSED", Map.of());
            endIfPending(principal, connection);
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    connection.institutionName() + " did not get your approval, so nothing was connected.");
        }
        ProviderGrant grant;
        try {
            String verifier = vault.open(attempt.sealedVerifier(), verifierOwner(connection.id()));
            grant = gateway.readFinancialData(principal, connection.providerCode(), ConsentScope.READ_ACCOUNTS,
                    (provider, access) -> provider.completeAuthorization(
                            access, new AuthorizationAnswer(code, issuer, returnTo, verifier)));
        } catch (ProviderException exception) {
            throw failed(principal, connection, exception);
        }
        boolean stored = Boolean.TRUE.equals(transaction.execute(status -> {
            if (!connections.lockIn(connection, OPEN)) {
                return false;
            }
            connections.activate(connection, grants.seal(connection, grant), grant.reference());
            connections.recordEvent(connection, "AUTHORIZED", Map.of());
            return true;
        }));
        if (!stored) {
            grants.revoke(connection, grant);
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This connection was ended. Start again.");
        }
        ProviderConnection active = owned(principal, connection.id());
        sync.run(principal, active);
        return details(owned(principal, connection.id()));
    }

    /** Only chosen accounts are followed. The rest stay unread. */
    public ConnectionDetails choose(FinwatchUserPrincipal principal, UUID connectionId, Set<UUID> accountIds) {
        ProviderConnection connection = owned(principal, connectionId);
        Set<UUID> known = connections.findAccounts(connection).stream()
                .map(LinkedAccount::id).collect(Collectors.toSet());
        if (!known.containsAll(accountIds)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose accounts from this connection.");
        }
        connections.choose(connection, accountIds);
        connections.recordEvent(connection, "ACCOUNTS_CHOSEN", Map.of("accounts", accountIds.size()));
        return update(principal, connectionId);
    }

    public ConnectionDetails update(FinwatchUserPrincipal principal, UUID connectionId) {
        ProviderConnection connection = owned(principal, connectionId);
        boolean recent = connection.lastSyncedAt() != null && connection.lastError() == null
                && connection.lastSyncedAt().isAfter(Instant.now().minus(SHORTEST_WAIT));
        boolean somethingNew = connection.updateWaiting() || connections.findAccounts(connection).stream()
                .anyMatch(account -> account.chosen() && account.financialAccountId() == null);
        if (connection.status() == ConnectionStatus.ACTIVE && (somethingNew || !recent)) {
            sync.run(principal, connection);
        }
        return details(owned(principal, connectionId));
    }

    /** What is already in the person's records stays there. */
    public void disconnect(FinwatchUserPrincipal principal, UUID connectionId) {
        end(principal, owned(principal, connectionId));
    }

    /** @return false when the notification is not genuine, or the provider is unknown */
    public boolean notified(String providerCode, HttpHeaders headers, byte[] body) {
        Optional<ProviderNotification> notification = gateway.financialProvider(providerCode)
                .flatMap(provider -> provider.verifyNotification(headers, body));
        notification.ifPresent(genuine -> transaction.executeWithoutResult(status -> {
            if (connections.recordNotification(providerCode, hash(genuine.id()))) {
                connections.markUpdateWaiting(providerCode, genuine.grantReference());
            }
        }));
        return notification.isPresent();
    }

    private ProviderConnection open(
            FinwatchUserPrincipal principal,
            Services services,
            Institution institution,
            Set<ConsentScope> scopes,
            String policyVersion) {
        UUID tenantId = principal.tenantId();
        UUID userId = principal.userId();
        Optional<ProviderConnection> existing = connections.findOpen(tenantId, userId).stream()
                .filter(open -> open.providerCode().equals(institution.providerCode()))
                .findFirst();
        if (existing.isPresent()) {
            ProviderConnection connection = existing.get();
            Consent consent = consents.get(tenantId, userId, connection.consentId());
            boolean working = connection.status() == ConnectionStatus.ACTIVE && consent.status() == ConsentStatus.ACTIVE;
            if (working || !connection.institutionCode().equals(institution.code())) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "Disconnect " + connection.institutionName() + " before connecting again.");
            }
            consents.revoke(tenantId, userId, consent.id());
        }
        Consent consent = consents.grant(tenantId, userId, institution.providerCode(),
                ConsentPurpose.FINANCIAL_DATA_ACCESS, scopes, policyVersion);
        existing.ifPresent(connection -> connections.renew(connection, consent.id()));
        return owned(principal, existing.map(ProviderConnection::id).orElseGet(() -> connections.create(
                tenantId, userId, consent.id(), institution.providerCode(), services.country().code(),
                institution.code())));
    }

    /** An unfinished visit elsewhere is dropped, and old tokens never continue under a new consent. */
    private void clearOld(FinwatchUserPrincipal principal, ProviderConnection open, String institutionCode) {
        if (open.status() == ConnectionStatus.PENDING && !open.institutionCode().equals(institutionCode)) {
            end(principal, open);
        } else if (open.status() == ConnectionStatus.ACTIVE
                && consents.get(open.tenantId(), open.userId(), open.consentId()).status() != ConsentStatus.ACTIVE) {
            grants.endPermission(open);
        }
    }

    /** Leaves nothing half connected. A connection that worked before keeps its accounts. */
    private ResponseStatusException failed(
            FinwatchUserPrincipal principal, ProviderConnection connection, ProviderException exception) {
        LOG.info("Connection {} was not authorized: {}", connection.id(), exception.getMessage());
        connections.recordEvent(connection, "FAILED", Map.of("problem", exception.problem().name()));
        endIfPending(principal, connection);
        return new ResponseStatusException(HttpStatus.BAD_GATEWAY,
                connection.institutionName() + " could not complete this. Nothing was connected. Try again later.");
    }

    private void endIfPending(FinwatchUserPrincipal principal, ProviderConnection connection) {
        if (connection.status() == ConnectionStatus.PENDING) {
            end(principal, connection);
        }
    }

    private void end(FinwatchUserPrincipal principal, ProviderConnection connection) {
        // This already ends the connection, unless the consent had ended before.
        consents.revoke(principal.tenantId(), principal.userId(), connection.consentId());
        grants.disconnect(connection);
    }

    private ConnectionDetails details(ProviderConnection connection) {
        return new ConnectionDetails(connection,
                consents.get(connection.tenantId(), connection.userId(), connection.consentId()),
                connections.findAccounts(connection));
    }

    private ProviderConnection owned(FinwatchUserPrincipal principal, UUID connectionId) {
        return connections.find(principal.tenantId(), principal.userId(), connectionId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Connection not found."));
    }

    private Services services(FinwatchUserPrincipal principal) {
        return identity.residence(principal.userId()).map(Residence::countryCode).map(countries::services)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.CONFLICT, "Choose your country in Settings first."));
    }

    /** Never says that an institution can be connected unless every part it needs is in place. */
    private IntegrationStatus statusOf(Institution institution, Services services) {
        if (institution.status() != IntegrationStatus.ACTIVE) {
            return institution.status();
        }
        boolean offered = services.providers().stream().anyMatch(provider ->
                provider.kind() == ProviderKind.FINANCIAL_DATA && provider.code().equals(institution.providerCode()));
        boolean ready = offered && vault.ready() && provider(institution).filter(FinancialDataProvider::ready).isPresent()
                && health.isAnswering(institution.providerCode());
        return ready ? IntegrationStatus.ACTIVE : IntegrationStatus.TEMPORARILY_UNAVAILABLE;
    }

    private Optional<FinancialDataProvider> provider(Institution institution) {
        return Optional.ofNullable(institution.providerCode()).flatMap(gateway::financialProvider);
    }

    private static String verifierOwner(UUID connectionId) {
        return "verifier:" + connectionId;
    }

    private String secret() {
        byte[] value = new byte[32];
        random.nextBytes(value);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(value);
    }

    private static byte[] hash(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is required by the Java runtime", exception);
        }
    }

    /** @param scopes what can be asked for, empty when there is no working integration */
    public record OfferedInstitution(Institution institution, IntegrationStatus status, Set<ConsentScope> scopes) {
    }

    public record ConnectionDetails(ProviderConnection connection, Consent consent, List<LinkedAccount> accounts) {
    }
}
