package com.finwatch.connection.application;

import com.finwatch.account.application.FinancialAccountService;
import com.finwatch.account.domain.AccountClass;
import com.finwatch.account.domain.AccountStatus;
import com.finwatch.account.domain.AccountType;
import com.finwatch.account.domain.FinancialAccount;
import com.finwatch.connection.application.Reconciliation.Comparison;
import com.finwatch.connection.domain.ConnectionStatus;
import com.finwatch.connection.domain.LinkedAccount;
import com.finwatch.connection.domain.ProviderConnection;
import com.finwatch.connection.infrastructure.JdbcConnectionRepository;
import com.finwatch.connection.infrastructure.JdbcConnectionRepository.Attempt;
import com.finwatch.connection.infrastructure.JdbcExternalLineRepository;
import com.finwatch.connection.infrastructure.JdbcExternalLineRepository.Position;
import com.finwatch.consent.application.ConsentService;
import com.finwatch.consent.domain.Consent;
import com.finwatch.consent.domain.ConsentPurpose;
import com.finwatch.consent.domain.ConsentScope;
import com.finwatch.consent.domain.ConsentStatus;
import com.finwatch.country.application.Country;
import com.finwatch.country.application.Country.Institution;
import com.finwatch.country.application.Country.IntegrationStatus;
import com.finwatch.country.application.Country.ProviderKind;
import com.finwatch.country.application.Country.Route;
import com.finwatch.country.application.Country.Services;
import com.finwatch.country.application.Country.SignInType;
import com.finwatch.country.application.Country.Stage;
import com.finwatch.country.application.CountryService;
import com.finwatch.country.application.InstitutionRef;
import com.finwatch.identity.application.FinwatchUserPrincipal;
import com.finwatch.identity.application.IdentityService;
import com.finwatch.identity.infrastructure.JdbcIdentityRepository.Residence;
import com.finwatch.providers.application.FinancialDataProvider;
import com.finwatch.providers.application.FinancialDataProvider.ApprovalPage;
import com.finwatch.providers.application.FinancialDataProvider.ApprovalStart;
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
import org.springframework.dao.DuplicateKeyException;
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
import java.util.HashMap;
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
    private static final Set<AccountType> JOINABLE =
            EnumSet.of(AccountType.BANK, AccountType.SAVINGS, AccountType.MOBILE_MONEY);

    private final SecureRandom random = new SecureRandom();
    private final JdbcConnectionRepository connections;
    private final JdbcExternalLineRepository externalLines;
    private final FinancialAccountService accounts;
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
            JdbcExternalLineRepository externalLines,
            FinancialAccountService accounts,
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
        this.externalLines = externalLines;
        this.accounts = accounts;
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

    /**
     * The institutions of a country, with what FINWATCH can really do with each today.
     *
     * @param countryCode null for the person's own country
     */
    public List<OfferedInstitution> institutions(FinwatchUserPrincipal principal, String countryCode) {
        Services services = services(principal, countryCode);
        return services.institutions().stream()
                .map(institution -> new OfferedInstitution(
                        institution, statusOf(institution, services),
                        route(institution, services, null).flatMap(route -> gateway.financialProvider(route.providerCode()))
                                .map(FinancialDataProvider::scopes).orElse(Set.of()),
                        route(institution, services, null).flatMap(route -> services.providers().stream()
                                .filter(provider -> provider.code().equals(route.providerCode()))
                                .map(Country.Provider::name).findFirst()).orElse(null)))
                .toList();
    }

    /** The countries with listed institutions, and how many of those can be connected today. */
    public List<OfferedCountry> countries() {
        return countries.withInstitutions().stream()
                .map(services -> new OfferedCountry(services.country(), services.institutions().size(),
                        (int) services.institutions().stream()
                                .filter(institution -> route(institution, services, null).isPresent()).count()))
                .toList();
    }

    public List<ConnectionDetails> list(FinwatchUserPrincipal principal) {
        return connections.findOpen(principal.tenantId(), principal.userId()).stream()
                .filter(connection -> connection.status() != ConnectionStatus.PENDING)
                .map(this::details)
                .toList();
    }

    /** Records the consent and returns what the browser needs to open the institution's own page. */
    public ApprovalStart start(
            FinwatchUserPrincipal principal,
            String countryCode,
            String institutionCode,
            Set<ConsentScope> scopes,
            String policyVersion) {
        Services services = services(principal, countryCode);
        Institution institution = services.institutions().stream()
                .filter(candidate -> candidate.code().equals(institutionCode))
                .findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Institution not found."));
        InstitutionRef wanted = new InstitutionRef(services.country().code(), institution.code());
        List<ProviderConnection> openBefore = connections.findOpen(principal.tenantId(), principal.userId());
        // A connection that worked before stays with its provider. Another one would name its accounts differently.
        String earlierProvider = openBefore.stream()
                .filter(open -> open.institution().equals(wanted) && open.status() != ConnectionStatus.PENDING)
                .map(ProviderConnection::providerCode).findFirst().orElse(null);
        Route route = route(institution, services, earlierProvider)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT,
                        "FINWATCH cannot connect to " + institution.name() + " now."));
        if (!scopes.contains(ConsentScope.READ_ACCOUNTS)
                || !gateway.financialProvider(route.providerCode()).orElseThrow().scopes().containsAll(scopes)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Choose account details, and only permissions this institution supports.");
        }

        openBefore.forEach(open -> clearOld(principal, open, wanted, route));
        String state = secret();
        String verifier = secret();
        ProviderConnection connection = transaction.execute(status -> {
            ProviderConnection opened = open(principal, wanted, route, scopes, policyVersion);
            connections.startAttempt(
                    opened, hash(state), vault.seal(verifier, verifierOwner(opened.id())), ATTEMPT_MINUTES);
            connections.recordEvent(opened, "STARTED", Map.of("scopes", scopes.stream().sorted().toList()));
            return opened;
        });
        try {
            ApprovalStart start = gateway.readFinancialData(principal, connection.providerCode(), wanted,
                    ConsentScope.READ_ACCOUNTS,
                    (provider, access) -> provider.startAuthorization(access, new AuthorizationRequest(
                            route.reference(), scopes, returnTo, state,
                            Base64.getUrlEncoder().withoutPadding().encodeToString(hash(verifier)))));
            if (start instanceof ApprovalPage(URI page)
                    && !"https".equals(page.getScheme()) && !"127.0.0.1".equals(page.getHost())) {
                throw new ProviderException(
                        ProviderException.Problem.UNUSABLE_ANSWER, "The authorization page is not secure");
            }
            return start;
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
            grant = gateway.readFinancialData(principal, connection.providerCode(), connection.institution(),
                    ConsentScope.READ_ACCOUNTS, (provider, access) -> provider.completeAuthorization(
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

    /**
     * Only chosen accounts are followed. The rest stay unread.
     *
     * @param joinTo for a chosen account, the FINWATCH account the person already keeps for it. The others get a
     *        new one
     */
    public ConnectionDetails choose(
            FinwatchUserPrincipal principal, UUID connectionId, Set<UUID> accountIds, Map<UUID, UUID> joinTo) {
        ProviderConnection connection = owned(principal, connectionId);
        Map<UUID, LinkedAccount> known = connections.findAccounts(connection).stream()
                .collect(Collectors.toMap(LinkedAccount::id, account -> account));
        if (!known.keySet().containsAll(accountIds) || !accountIds.containsAll(joinTo.keySet())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose accounts from this connection.");
        }
        joinTo.forEach((id, financialAccountId) -> requireJoinable(connection, known.get(id), financialAccountId));
        try {
            transaction.executeWithoutResult(status -> {
                joinTo.forEach((id, financialAccountId) -> connections.join(connection, id, financialAccountId));
                connections.choose(connection, accountIds);
                connections.recordEvent(connection, "ACCOUNTS_CHOSEN",
                        Map.of("accounts", accountIds.size(), "joined", joinTo.size()));
            });
        } catch (DuplicateKeyException exception) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "That FINWATCH account already follows another one.");
        }
        // A joined account has never been read, although it already has its FINWATCH account.
        return update(principal, connectionId,
                joinTo.keySet().stream().anyMatch(id -> known.get(id).financialAccountId() == null));
    }

    private void requireJoinable(ProviderConnection connection, LinkedAccount linked, UUID financialAccountId) {
        if (financialAccountId.equals(linked.financialAccountId())) {
            return;
        }
        if (linked.financialAccountId() != null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, linked.name() + " already has a FINWATCH account.");
        }
        FinancialAccount account;
        try {
            account = accounts.get(connection.tenantId(), financialAccountId);
        } catch (FinancialAccountService.AccountNotFoundException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose one of your own accounts.");
        }
        if (account.status() != AccountStatus.ACTIVE || account.accountClass() != AccountClass.ASSET
                || !account.currency().equals(linked.currency()) || !JOINABLE.contains(account.type())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Choose an active bank, savings or mobile money account in " + linked.currency() + ".");
        }
    }

    public ConnectionDetails update(FinwatchUserPrincipal principal, UUID connectionId) {
        return update(principal, connectionId, false);
    }

    private ConnectionDetails update(FinwatchUserPrincipal principal, UUID connectionId, boolean joined) {
        ProviderConnection connection = owned(principal, connectionId);
        boolean recent = connection.lastSyncedAt() != null && connection.lastError() == null
                && connection.lastSyncedAt().isAfter(Instant.now().minus(SHORTEST_WAIT));
        boolean somethingNew = joined || connection.updateWaiting() || connections.findAccounts(connection).stream()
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
            InstitutionRef institution,
            Route route,
            Set<ConsentScope> scopes,
            String policyVersion) {
        UUID tenantId = principal.tenantId();
        UUID userId = principal.userId();
        Optional<ProviderConnection> existing = connections.findOpen(tenantId, userId).stream()
                .filter(open -> open.institution().equals(institution))
                .findFirst();
        if (existing.isPresent()) {
            ProviderConnection connection = existing.get();
            Consent consent = consents.get(tenantId, userId, connection.consentId());
            if (connection.status() == ConnectionStatus.ACTIVE && consent.status() == ConsentStatus.ACTIVE) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "Disconnect " + connection.institutionName() + " before connecting again.");
            }
            consents.revoke(tenantId, userId, consent.id());
        }
        Consent consent = consents.grant(tenantId, userId, route.providerCode(), institution,
                ConsentPurpose.FINANCIAL_DATA_ACCESS, scopes, policyVersion);
        existing.ifPresent(connection -> connections.renew(connection, consent.id()));
        return owned(principal, existing.map(ProviderConnection::id).orElseGet(() -> connections.create(
                tenantId, userId, consent.id(), route.providerCode(), institution.countryCode(), institution.code())));
    }

    /** An unfinished visit elsewhere is dropped, and old tokens never continue under a new consent. */
    private void clearOld(
            FinwatchUserPrincipal principal, ProviderConnection open, InstitutionRef wanted, Route route) {
        boolean same = open.institution().equals(wanted) && open.providerCode().equals(route.providerCode());
        if (open.status() == ConnectionStatus.PENDING && !same) {
            end(principal, open);
        } else if (same && open.status() == ConnectionStatus.ACTIVE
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
        Map<UUID, Position> positions = externalLines.findPositions(connection.tenantId());
        List<LinkedAccount> linked = connections.findAccounts(connection);
        Map<UUID, Comparison> comparisons = new HashMap<>();
        for (LinkedAccount account : linked) {
            Comparison comparison = account.financialAccountId() == null ? null
                    : Reconciliation.compare(account, positions.get(account.financialAccountId()));
            if (comparison != null) {
                comparisons.put(account.id(), comparison);
            }
        }
        return new ConnectionDetails(connection,
                consents.get(connection.tenantId(), connection.userId(), connection.consentId()), linked, comparisons);
    }

    private ProviderConnection owned(FinwatchUserPrincipal principal, UUID connectionId) {
        return connections.find(principal.tenantId(), principal.userId(), connectionId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Connection not found."));
    }

    private Services services(FinwatchUserPrincipal principal, String countryCode) {
        if (countryCode != null) {
            return countries.services(countryCode);
        }
        return identity.residence(principal.userId()).map(Residence::countryCode).map(countries::services)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.CONFLICT, "Choose your country in Settings first."));
    }

    /** Never says that an institution can be connected unless every part it needs is in place. */
    private IntegrationStatus statusOf(Institution institution, Services services) {
        if (route(institution, services, null).isPresent()) {
            return IntegrationStatus.ACTIVE;
        }
        boolean promised = institution.status() == IntegrationStatus.ACTIVE || institution.routes().stream()
                .anyMatch(route -> route.stage() == Stage.PRODUCTION || route.stage() == Stage.SUSPENDED);
        return promised ? IntegrationStatus.TEMPORARILY_UNAVAILABLE : institution.status();
    }

    /**
     * The preferred provider that works now and lets people sign in on the institution's own page.
     *
     * @param onlyProvider the only one to consider, or null
     */
    private Optional<Route> route(Institution institution, Services services, String onlyProvider) {
        return institution.routes().stream()
                .filter(route -> route.stage() == Stage.PRODUCTION
                        && (onlyProvider == null || onlyProvider.equals(route.providerCode()))
                        && vault.ready()
                        && services.providers().stream().anyMatch(provider -> provider.kind() == ProviderKind.FINANCIAL_DATA
                                && provider.signIn() == SignInType.BANK_PAGE
                                && provider.code().equals(route.providerCode()))
                        && gateway.financialProvider(route.providerCode()).filter(FinancialDataProvider::ready).isPresent()
                        && health.isAnswering(route.providerCode()))
                .findFirst();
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
    /** @param providerName the company that would read the data for FINWATCH, or null when nothing can be connected */
    public record OfferedInstitution(
            Institution institution, IntegrationStatus status, Set<ConsentScope> scopes, String providerName) {
    }

    /** @param connectable how many of them work today */
    public record OfferedCountry(Country country, int institutions, int connectable) {
    }

    /** @param comparisons the balances of each followed account, by the linked account's ID */
    public record ConnectionDetails(
            ProviderConnection connection,
            Consent consent,
            List<LinkedAccount> accounts,
            Map<UUID, Comparison> comparisons) {
    }
}
