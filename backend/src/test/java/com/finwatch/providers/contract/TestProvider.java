package com.finwatch.providers.contract;

import com.finwatch.account.domain.AccountType;
import com.finwatch.consent.domain.ConsentScope;
import com.finwatch.providers.application.FinancialDataProvider;
import com.finwatch.providers.application.ProviderException;
import com.finwatch.providers.application.ProviderException.Problem;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** What the two made-up providers share: accounts that a test fills in. Each hides them behind its own habits. */
public abstract class TestProvider implements FinancialDataProvider {
    public final Map<String, Account> accounts = new LinkedHashMap<>();
    public final List<String> calls = new ArrayList<>();
    public boolean ready = true;
    public Problem problem;

    public void reset() {
        accounts.clear();
        calls.clear();
        ready = true;
        problem = null;
    }

    public Account account(String id, AccountType type, String number, String balance) {
        Account account = new Account(id, type, number, new BigDecimal(balance));
        accounts.put(id, account);
        return account;
    }

    @Override
    public boolean ready() {
        return ready;
    }

    @Override
    public Set<ConsentScope> scopes() {
        return EnumSet.of(ConsentScope.READ_ACCOUNTS, ConsentScope.READ_BALANCES, ConsentScope.READ_TRANSACTIONS);
    }

    protected void called(String operation) {
        calls.add(operation);
        if (problem != null) {
            throw new ProviderException(problem, "test");
        }
    }

    protected Account account(String id) {
        Account account = accounts.get(id);
        if (account == null) {
            throw new ProviderException(Problem.REFUSED, "No such account");
        }
        return account;
    }

    public static final class Account {
        final String id;
        final AccountType type;
        final String number;
        public BigDecimal balance;
        final List<Change> changes = new ArrayList<>();

        private Account(String id, AccountType type, String number, BigDecimal balance) {
            this.id = id;
            this.type = type;
            this.number = number;
            this.balance = balance;
        }

        /** A final line. It moves the balance only when {@code moves} is true. */
        public Account line(String id, String amount, LocalDate day, String text, String reference) {
            return change(new Change(id, new BigDecimal(amount), day, text, reference, false, false));
        }

        public Account pending(String id, String amount, LocalDate day, String text) {
            return change(new Change(id, new BigDecimal(amount), day, text, null, true, false));
        }

        public Account withdraw(String id) {
            return change(new Change(id, BigDecimal.ZERO, null, null, null, false, true));
        }

        public Account balance(String balance) {
            this.balance = new BigDecimal(balance);
            return this;
        }

        private Account change(Change change) {
            changes.add(change);
            return this;
        }

        /** The latest state of each line that still exists. */
        List<Change> current() {
            Map<String, Change> latest = new LinkedHashMap<>();
            changes.forEach(change -> latest.put(change.id, change));
            return latest.values().stream().filter(change -> !change.removed).toList();
        }
    }

    record Change(String id, BigDecimal amount, LocalDate day, String text, String reference, boolean pending,
            boolean removed) {
    }
}
