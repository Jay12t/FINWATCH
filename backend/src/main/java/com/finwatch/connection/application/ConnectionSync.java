package com.finwatch.connection.application;

import com.finwatch.account.application.FinancialAccountService;
import com.finwatch.account.domain.AccountClass;
import com.finwatch.account.domain.AccountStatus;
import com.finwatch.account.domain.AccountType;
import com.finwatch.account.domain.FinancialAccount;
import com.finwatch.connection.domain.ConnectionStatus;
import com.finwatch.connection.domain.LinkedAccount;
import com.finwatch.connection.domain.ProviderConnection;
import com.finwatch.connection.infrastructure.JdbcConnectionRepository;
import com.finwatch.consent.application.AuthorizedAccess;
import com.finwatch.consent.application.ConsentService;
import com.finwatch.consent.domain.Consent;
import com.finwatch.consent.domain.ConsentScope;
import com.finwatch.consent.domain.ConsentStatus;
import com.finwatch.identity.application.FinwatchUserPrincipal;
import com.finwatch.ledger.application.StatementImportService;
import com.finwatch.ledger.application.StatementImportService.ImportCommand;
import com.finwatch.ledger.application.StatementImportService.ImportLine;
import com.finwatch.ledger.application.StatementImportService.Line;
import com.finwatch.ledger.application.TransactionException;
import com.finwatch.ledger.domain.TransactionType;
import com.finwatch.providers.application.FinancialDataProvider;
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
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Reads what the person allowed and adds it to their records. Transactions are posted through the same path
 * as an imported statement, so each is recorded once however often it is read. The institution's balance is
 * kept beside the FINWATCH balance and never replaces it.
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
    private final StatementImportService statements;
    private final TransactionTemplate transaction;

    ConnectionSync(
            JdbcConnectionRepository connections,
            ConnectionGrants grants,
            ProviderGateway gateway,
            ConsentService consents,
            TokenVault vault,
            FinancialAccountService accounts,
            StatementImportService statements,
            Optional<PlatformTransactionManager> transactions) {
        this.connections = connections;
        this.grants = grants;
        this.gateway = gateway;
        this.consents = consents;
        this.vault = vault;
        this.accounts = accounts;
        this.statements = statements;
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
        LocalDate from = before.syncedThrough() == null
                ? today.minusDays(FIRST_DAYS) : before.syncedThrough().minusDays(OVERLAP_DAYS);
        List<ImportLine> lines = readTransactions
                ? lines(readTransactions(reader, providerAccountId, from), before, today) : List.of();

        ProviderConnection connection = reader.connection;
        store(connection, () -> {
            // Read again under the lock, in case a very slow earlier update has just finished.
            LinkedAccount account = connections.findAccounts(connection).stream()
                    .filter(candidate -> candidate.id().equals(before.id())).findFirst().orElseThrow();
            FinancialAccount tracked = account.financialAccountId() == null
                    ? create(connection, account, balance)
                    : accounts.get(connection.tenantId(), account.financialAccountId());
            // A paused or archived account takes no transactions. They are read again once it is active.
            boolean open = tracked.status() == AccountStatus.ACTIVE;
            if (open && !lines.isEmpty()) {
                // The first balance already includes the transactions that are read with it.
                boolean keepBalance = account.syncedThrough() == null && balance != null;
                statements.record(new ImportCommand(connection.tenantId(), connection.userId(), tracked.id(),
                        account.currency(), keepBalance, lines));
            }
            connections.saveAccount(connection, new LinkedAccount(
                    account.id(), account.sealedProviderId(), account.name(), account.type(),
                    account.accountNumberLast4(), account.currency(), account.chosen(), tracked.id(),
                    balance == null ? null : balance.current(),
                    balance == null ? null : balance.available(),
                    balance == null ? null : Optional.ofNullable(balance.asOf()).orElseGet(Instant::now),
                    open && readTransactions ? today : account.syncedThrough()));
            connections.recordEvent(connection, "DATA_RECEIVED", Map.of(
                    "account", account.id().toString(),
                    "balance", balance != null,
                    "transactions", lines.size()));
        });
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

    private List<ProviderTransaction> readTransactions(Reader reader, String providerAccountId, LocalDate from) {
        List<ProviderTransaction> transactions = new ArrayList<>();
        String cursor = null;
        for (int page = 0; page < MAX_PAGES; page++) {
            String current = cursor;
            TransactionPage answer = reader.read(ConsentScope.READ_TRANSACTIONS, (provider, access, grant) ->
                    provider.transactions(access, grant, providerAccountId, from, current));
            transactions.addAll(answer.transactions());
            cursor = answer.nextCursor();
            if (transactions.size() > MAX_TRANSACTIONS) {
                break;
            }
            if (cursor == null) {
                return transactions;
            }
        }
        throw unusable("more transactions than one update can hold");
    }

    private static List<ImportLine> lines(
            List<ProviderTransaction> transactions, LinkedAccount account, LocalDate today) {
        Map<String, Integer> alike = new HashMap<>();
        Set<String> seen = new HashSet<>();
        List<ImportLine> lines = new ArrayList<>();
        for (ProviderTransaction transaction : transactions) {
            if (transaction.pending()) {
                continue;
            }
            if (transaction.occurredOn() == null) {
                throw unusable("a transaction without a date");
            }
            requireMoney(transaction.amount(), transaction.currency(), account);
            if (transaction.amount().signum() == 0 || transaction.occurredOn().isAfter(today)) {
                continue;
            }
            String source = "provider|" + source(transaction, alike);
            if (seen.add(source)) {
                lines.add(new ImportLine(
                        new Line(transaction.amount().signum() > 0 ? TransactionType.INCOME : TransactionType.EXPENSE,
                                transaction.amount().abs().stripTrailingZeros(), transaction.occurredOn(), source),
                        null, description(transaction)));
            }
        }
        return lines;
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
                account.currency(), false, null, null, null, null, null);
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
            return gateway.readFinancialData(principal, connection.providerCode(), scope,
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
