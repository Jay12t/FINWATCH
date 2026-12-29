package com.finwatch.connection.application;

import com.finwatch.account.application.FinancialAccountService;
import com.finwatch.account.domain.AccountClass;
import com.finwatch.account.domain.AccountType;
import com.finwatch.account.domain.FinancialAccount;
import com.finwatch.connection.domain.ConnectionStatus;
import com.finwatch.connection.domain.ExternalLine;
import com.finwatch.connection.domain.ExternalLine.Status;
import com.finwatch.connection.domain.LinkedAccount;
import com.finwatch.connection.domain.ProviderConnection;
import com.finwatch.connection.infrastructure.JdbcConnectionRepository;
import com.finwatch.connection.infrastructure.JdbcExternalLineRepository;
import com.finwatch.consent.application.AuthorizedAccess;
import com.finwatch.consent.application.ConsentService;
import com.finwatch.consent.domain.Consent;
import com.finwatch.consent.domain.ConsentScope;
import com.finwatch.consent.domain.ConsentStatus;
import com.finwatch.identity.application.FinwatchUserPrincipal;
import com.finwatch.ledger.application.IdempotentSubmission;
import com.finwatch.ledger.application.TransactionException;
import com.finwatch.providers.application.FinancialDataProvider;
import com.finwatch.providers.application.FinancialDataProvider.Capabilities;
import com.finwatch.providers.application.FinancialDataProvider.ProviderAccount;
import com.finwatch.providers.application.FinancialDataProvider.ProviderBalance;
import com.finwatch.providers.application.FinancialDataProvider.ProviderTransaction;
import com.finwatch.providers.application.FinancialDataProvider.TransactionPage;
import com.finwatch.providers.application.ProviderException;
import com.finwatch.providers.application.ProviderException.Problem;
import com.finwatch.providers.application.ProviderGateway;
import com.finwatch.providers.application.ProviderGrant;
import com.finwatch.providers.application.TokenVault;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Reads what the person allowed. Lines are stored first and then matched by {@link Reconciliation}, which adds
 * the new ones to the person's records. The institution's balance is kept beside the FINWATCH balance and never
 * replaces it.
 */
@Service
public class ConnectionSync {
    private static final Logger LOG = LoggerFactory.getLogger(ConnectionSync.class);
    private static final int FIRST_DAYS = 90;
    /** Read again each time, because institutions add some transactions late. */
    private static final int OVERLAP_DAYS = 10;
    private static final int MAX_PAGES = 50;
    private static final int MAX_TRANSACTIONS = 5000;
    private static final Set<AccountType> SUPPORTED =
            EnumSet.of(AccountType.BANK, AccountType.SAVINGS, AccountType.MOBILE_MONEY);

    private final JdbcConnectionRepository connections;
    private final ConnectionGrants grants;
    private final ProviderGateway gateway;
    private final ConsentService consents;
    private final TokenVault vault;
    private final FinancialAccountService accounts;
    private final ExternalLines externalLines;
    private final JdbcExternalLineRepository externalRecords;
    private final Reconciliation reconciliation;
    private final TransactionTemplate transaction;

    ConnectionSync(
            JdbcConnectionRepository connections,
            ConnectionGrants grants,
            ProviderGateway gateway,
            ConsentService consents,
            TokenVault vault,
            FinancialAccountService accounts,
            ExternalLines externalLines,
            JdbcExternalLineRepository externalRecords,
            Reconciliation reconciliation,
            Optional<PlatformTransactionManager> transactions) {
        this.connections = connections;
        this.grants = grants;
        this.gateway = gateway;
        this.consents = consents;
        this.vault = vault;
        this.accounts = accounts;
        this.externalLines = externalLines;
        this.externalRecords = externalRecords;
        this.reconciliation = reconciliation;
        this.transaction = transactions.map(TransactionTemplate::new).orElse(null);
    }

    /** A problem at the provider does not fail the request. It is kept on the connection for the person to see. */
    void run(FinwatchUserPrincipal principal, ProviderConnection connection) {
        if (!connections.claim(connection)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This connection is already updating, or has ended.");
        }
        String error = "UNEXPECTED";
        try {
            update(new Reader(principal, connection));
            settle(connection);
            error = null;
        } catch (ProviderException exception) {
            error = exception.problem().name();
            LOG.info("Connection {} stopped updating: {}", connection.id(), exception.getMessage());
            if (exception.problem() == Problem.AUTHORIZATION_ENDED) {
                grants.endPermission(connection);
            }
        } catch (ResponseStatusException exception) {
            // The gateway refused: the consent ended, or the provider was switched off.
            Consent consent = consents.get(principal.tenantId(), principal.userId(), connection.consentId());
            boolean ended = consent.status() != ConsentStatus.ACTIVE;
            error = ended ? Problem.AUTHORIZATION_ENDED.name() : Problem.UNAVAILABLE.name();
            if (ended) {
                grants.endPermission(connection);
            }
        } finally {
            if (error != null) {
                connections.recordEvent(connection, "UPDATE_FAILED", Map.of("problem", error));
            }
            connections.release(connection, error);
        }
    }

    private void update(Reader reader) {
        ProviderConnection connection = reader.connection;
        List<ProviderAccount> reported = reader.read(ConsentScope.READ_ACCOUNTS, FinancialDataProvider::accounts);
        Map<String, LinkedAccount> known = new HashMap<>();
        for (LinkedAccount account : connections.findAccounts(connection)) {
            known.put(vault.open(account.sealedProviderId(), account.id()), account);
        }
        List<LinkedAccount> added = new ArrayList<>();
        Set<String> present = new HashSet<>();
        for (ProviderAccount account : reported) {
            if (isUsable(account) && present.add(account.providerAccountId())
                    && !known.containsKey(account.providerAccountId())) {
                added.add(linked(account, connection));
            }
        }
        store(connection, () -> added.forEach(account -> connections.addAccount(connection, account)));
        connections.recordEvent(connection, "ACCOUNTS_RECEIVED", Map.of("accounts", present.size()));

        for (Map.Entry<String, LinkedAccount> entry : known.entrySet()) {
            if (entry.getValue().chosen() && present.contains(entry.getKey())) {
                update(reader, entry.getKey(), entry.getValue());
            }
        }
    }

    private void update(Reader reader, String providerAccountId, LinkedAccount before) {
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        ProviderBalance balance = reader.allows(ConsentScope.READ_BALANCES)
                ? reader.read(ConsentScope.READ_BALANCES,
                        (provider, access, grant) -> provider.balance(access, grant, providerAccountId))
                : null;
        if (balance != null) {
            requireMoney(balance.current(), balance.currency(), before);
            if (balance.available() != null) {
                requireMoney(balance.available(), balance.currency(), before);
            }
        }
        boolean readTransactions = reader.allows(ConsentScope.READ_TRANSACTIONS);
        Capabilities capabilities = gateway.financialProvider(reader.connection.providerCode())
                .orElseThrow(() -> new ProviderException(Problem.UNAVAILABLE, "The provider is switched off"))
                .capabilities();
        LocalDate earliest = today.minusDays(Math.min(FIRST_DAYS, capabilities.historyDays()));
        LocalDate next = before.syncedThrough() == null
                ? earliest : before.syncedThrough().minusDays(OVERLAP_DAYS);
        LocalDate from = next.isBefore(today.minusDays(capabilities.historyDays()))
                ? today.minusDays(capabilities.historyDays()) : next;
        String position = capabilities.incremental() && before.sealedPosition() != null
                ? vault.open(before.sealedPosition(), positionOwner(before)) : null;
        TransactionPage read = readTransactions
                ? readTransactions(reader, providerAccountId, from, position) : new TransactionPage(List.of(), null);
        if (!capabilities.incremental() && !read.removed().isEmpty()) {
            throw unusable("withdrawn lines it should not name");
        }

        ProviderConnection connection = reader.connection;
        store(connection, () -> {
            // Read again under the lock, in case a very slow earlier update has just finished.
            LinkedAccount account = connections.findAccounts(connection).stream()
                    .filter(candidate -> candidate.id().equals(before.id())).findFirst().orElseThrow();
            FinancialAccount tracked = account.financialAccountId() == null
                    ? create(connection, account, balance)
                    : accounts.get(connection.tenantId(), account.financialAccountId());
            if (readTransactions) {
                // The first balance already includes the transactions that are read with it, and following an
                // account the person already had never changes its balance.
                boolean opening = account.syncedThrough() == null
                        && (balance != null || account.financialAccountId() != null);
                externalLines.receive(connection, tracked.id(),
                        lines(read.transactions(), connection, account, tracked.id(), opening, today),
                        read.removed().stream().map(id -> hash(tracked.id(), "id|" + id)).collect(Collectors.toSet()),
                        capabilities.incremental() ? null : from);
            }
            Instant asOf = balance == null ? null : Optional.ofNullable(balance.asOf()).orElseGet(Instant::now);
            if (balance != null) {
                externalRecords.addBalance(connection, tracked.id(), balance.current(), balance.available(),
                        account.currency(), asOf);
            }
            connections.saveAccount(connection, new LinkedAccount(
                    account.id(), account.sealedProviderId(), account.name(), account.type(),
                    account.accountNumberLast4(), account.currency(), account.chosen(), tracked.id(),
                    balance == null ? null : balance.current(),
                    balance == null ? null : balance.available(),
                    asOf,
                    readTransactions ? today : account.syncedThrough(),
                    read.position() == null ? account.sealedPosition()
                            : vault.seal(read.position(), positionOwner(account))));
            connections.recordEvent(connection, "DATA_RECEIVED", Map.of(
                    "account", account.id().toString(),
                    "balance", balance != null,
                    "transactions", read.transactions().size()));
        });
    }

    /** Runs after everything was stored, so a stop in between loses nothing: the next update continues here. */
    private void settle(ProviderConnection connection) {
        try {
            reconciliation.settle(connection.tenantId(), connection.userId());
        } catch (TransactionException exception) {
            throw unusable("a transaction the ledger refused");
        }
    }

    /** Nothing is stored once the person has disconnected, even if the provider's answer was on its way. */
    private void store(ProviderConnection connection, Runnable work) {
        try {
            transaction.executeWithoutResult(status -> {
                if (!connections.lockIn(connection, EnumSet.of(ConnectionStatus.ACTIVE))) {
                    throw new ResponseStatusException(HttpStatus.CONFLICT, "This connection has ended.");
                }
                work.run();
            });
        } catch (TransactionException exception) {
            throw unusable("a transaction the ledger refused");
        }
    }

    private FinancialAccount create(ProviderConnection connection, LinkedAccount account, ProviderBalance balance) {
        return accounts.create(connection.tenantId(), connection.userId(), account.name(), account.type(),
                AccountClass.ASSET, connection.institutionName(), account.accountNumberLast4(), account.currency(),
                balance == null ? BigDecimal.ZERO : balance.current(), true);
    }

    /** Every page as one. */
    private TransactionPage readTransactions(
            Reader reader, String providerAccountId, LocalDate from, String position) {
        List<ProviderTransaction> transactions = new ArrayList<>();
        List<String> removed = new ArrayList<>();
        String cursor = position;
        for (int page = 0; page < MAX_PAGES; page++) {
            String current = cursor;
            TransactionPage answer = reader.read(ConsentScope.READ_TRANSACTIONS, (provider, access, grant) ->
                    provider.transactions(access, grant, providerAccountId, from, current));
            transactions.addAll(answer.transactions());
            removed.addAll(answer.removed());
            cursor = answer.nextCursor();
            if (transactions.size() > MAX_TRANSACTIONS) {
                break;
            }
            if (cursor == null) {
                return new TransactionPage(transactions, removed, null, answer.position());
            }
        }
        throw unusable("more transactions than one update can hold");
    }

    private static List<ExternalLine> lines(List<ProviderTransaction> transactions, ProviderConnection connection,
            LinkedAccount account, UUID accountId, boolean opening, LocalDate today) {
        Map<String, Integer> alike = new HashMap<>();
        Map<String, ExternalLine> lines = new LinkedHashMap<>();
        // Final lines first, so that a pending one with the same text does not take their place.
        for (ProviderTransaction transaction : transactions.stream()
                .sorted(Comparator.comparing(ProviderTransaction::pending)).toList()) {
            if (transaction.occurredOn() == null) {
                if (transaction.pending()) {
                    continue;
                }
                throw unusable("a transaction without a date");
            }
            requireMoney(transaction.amount(), transaction.currency(), account);
            if (transaction.amount().signum() == 0 || transaction.occurredOn().isAfter(today)) {
                continue;
            }
            String reference = limit(clean(transaction.reference()), 120);
            String source = hash(accountId, source(transaction, alike));
            lines.putIfAbsent(source, new ExternalLine(UUID.randomUUID(), connection.id(), accountId, source,
                    transaction.amount(), account.currency(), transaction.occurredOn(), description(transaction),
                    reference.isEmpty() ? null : reference, transaction.pending() ? Status.PENDING : Status.NEW,
                    opening && !transaction.pending(), null, null, null, null, null, null, 0, false));
        }
        return List.copyOf(lines.values());
    }

    private static String hash(UUID accountId, String source) {
        return HexFormat.of().formatHex(IdempotentSubmission.hash(accountId, source));
    }

    private static String positionOwner(LinkedAccount account) {
        return "position:" + account.id();
    }

    /** Without an ID, equal transactions are told apart by counting them. A day is always read whole. */
    private static String source(ProviderTransaction transaction, Map<String, Integer> alike) {
        if (transaction.providerTransactionId() != null && !transaction.providerTransactionId().isBlank()) {
            return "id|" + transaction.providerTransactionId();
        }
        String content = String.join("|", transaction.occurredOn().toString(),
                transaction.amount().stripTrailingZeros().toPlainString(),
                String.valueOf(transaction.reference()), String.valueOf(transaction.description()));
        return "content|" + alike.merge(content, 1, Integer::sum) + "|" + content;
    }

    private static String description(ProviderTransaction transaction) {
        String description = clean(transaction.description());
        String reference = clean(transaction.reference());
        if (description.isEmpty()) {
            description = transaction.amount().signum() > 0 ? "Money in" : "Money out";
        }
        String text = reference.isEmpty() || description.contains(reference)
                ? description : description + " · Ref " + reference;
        return limit(text, 500);
    }

    private static boolean isUsable(ProviderAccount account) {
        return account.providerAccountId() != null && !account.providerAccountId().isBlank()
                && account.providerAccountId().length() <= 500
                && account.type() != null && SUPPORTED.contains(account.type())
                && account.currency() != null && account.currency().matches("[A-Z]{3}");
    }

    private LinkedAccount linked(ProviderAccount account, ProviderConnection connection) {
        UUID id = UUID.randomUUID();
        String name = clean(account.name());
        String number = account.accountNumber() == null ? "" : account.accountNumber().replaceAll("[\\s-]", "");
        return new LinkedAccount(
                id, vault.seal(account.providerAccountId(), id),
                limit(name.isEmpty() ? connection.institutionName() : name, 100),
                account.type(),
                number.matches(".*[0-9]{4}") ? number.substring(number.length() - 4) : null,
                account.currency(), false, null, null, null, null, null, null);
    }

    private static void requireMoney(BigDecimal amount, String currency, LinkedAccount account) {
        if (amount == null || !account.currency().equals(currency)
                || amount.stripTrailingZeros().scale() > 8
                || amount.abs().compareTo(BigDecimal.TEN.pow(15)) >= 0) {
            throw unusable("an amount that cannot be recorded");
        }
    }

    private static String clean(String text) {
        return text == null ? "" : text.replaceAll("\\p{Cntrl}+", " ").strip();
    }

    private static String limit(String text, int length) {
        return text.length() <= length ? text : text.substring(0, length).strip();
    }

    private static ProviderException unusable(String reason) {
        return new ProviderException(Problem.UNUSABLE_ANSWER, "The provider sent " + reason);
    }

    private interface Read<T> {
        T from(FinancialDataProvider provider, AuthorizedAccess access, ProviderGrant grant);
    }

    /** One update's way to the provider. It renews the access token when needed, at most once. */
    private final class Reader {
        private final FinwatchUserPrincipal principal;
        private final ProviderConnection connection;
        private final Set<ConsentScope> scopes;
        private ProviderGrant grant;
        private boolean renewed;

        private Reader(FinwatchUserPrincipal principal, ProviderConnection connection) {
            this.principal = principal;
            this.connection = connection;
            this.scopes = consents.get(principal.tenantId(), principal.userId(), connection.consentId()).scopes();
            this.grant = grants.open(connection).orElseThrow(() ->
                    new ProviderException(Problem.AUTHORIZATION_ENDED, "No permission is stored"));
        }

        private boolean allows(ConsentScope scope) {
            return scopes.contains(scope);
        }

        private <T> T read(ConsentScope scope, Read<T> operation) {
            if (!renewed && grant.expiresAt() != null && grant.expiresAt().isBefore(Instant.now().plusSeconds(60))) {
                renew();
            }
            try {
                return call(scope, operation);
            } catch (ProviderException exception) {
                if (exception.problem() != Problem.AUTHORIZATION_ENDED || renewed) {
                    throw exception;
                }
                renew();
                return call(scope, operation);
            }
        }

        /** The consent is checked again here, before every single request. */
        private <T> T call(ConsentScope scope, Read<T> operation) {
            return gateway.readFinancialData(principal, connection.providerCode(), connection.institution(), scope,
                    (provider, access) -> operation.from(provider, access, grant));
        }

        private void renew() {
            renewed = true;
            ProviderGrant fresh = call(ConsentScope.READ_ACCOUNTS, FinancialDataProvider::refresh);
            grant = fresh;
            try {
                store(connection, () -> {
                    connections.saveGrant(connection, grants.seal(connection, fresh));
                    connections.recordEvent(connection, "TOKEN_REFRESHED", Map.of());
                });
            } catch (ResponseStatusException exception) {
                grants.revoke(connection, fresh);
                throw exception;
            }
        }
    }
}
