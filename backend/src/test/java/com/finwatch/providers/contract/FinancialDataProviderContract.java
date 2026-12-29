package com.finwatch.providers.contract;

import com.finwatch.account.domain.AccountType;
import com.finwatch.consent.application.AuthorizedAccess;
import com.finwatch.consent.application.TestAccess;
import com.finwatch.consent.domain.ConsentScope;
import com.finwatch.providers.application.FinancialDataProvider;
import com.finwatch.providers.application.FinancialDataProvider.ApprovalPage;
import com.finwatch.providers.application.FinancialDataProvider.ApprovalWindow;
import com.finwatch.providers.application.FinancialDataProvider.AuthorizationAnswer;
import com.finwatch.providers.application.FinancialDataProvider.AuthorizationRequest;
import com.finwatch.providers.application.FinancialDataProvider.ProviderAccount;
import com.finwatch.providers.application.FinancialDataProvider.ProviderTransaction;
import com.finwatch.providers.application.FinancialDataProvider.TransactionPage;
import com.finwatch.providers.application.ProviderException;
import com.finwatch.providers.application.ProviderException.Problem;
import com.finwatch.providers.application.ProviderGrant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;

import java.net.URI;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * What FINWATCH relies on, whichever provider it is. Every adapter must have a test class that extends this one
 * and fills its provider with the lines below.
 */
abstract class FinancialDataProviderContract {
    protected static final LocalDate TODAY = LocalDate.now(ZoneOffset.UTC);

    private FinancialDataProvider provider;

    /**
     * A provider with one bank account "A1", balance GHS 120.50, and three lines: "L1" of -20.50 three days ago
     * with reference "R1", "L2" of 100 yesterday, and "L3" of -5, today and still pending. "code" approves.
     */
    abstract FinancialDataProvider filled();

    /** Afterwards the provider reports L1 as -21.50, and withdraws L2. */
    abstract void changeLines();

    @BeforeEach
    void start() {
        provider = filled();
    }

    @Test
    void saysWhatItCanDo() {
        assertThat(provider.code()).matches("[a-z0-9-]{1,40}");
        assertThat(provider.scopes()).contains(ConsentScope.READ_ACCOUNTS).doesNotContain(ConsentScope.VERIFY_IDENTITY);
        assertThat(provider.capabilities().historyDays()).isPositive();
    }

    @Test
    void startsOnASecurePageOrInAWindowThatCarriesTheState() {
        switch (provider.startAuthorization(access(ConsentScope.READ_ACCOUNTS), request())) {
            case ApprovalPage(URI page) -> {
                assertThat(page.getScheme()).isEqualTo("https");
                assertThat(page.toString()).contains("the-state");
            }
            case ApprovalWindow window -> assertThat(window.settings()).containsValue("the-state");
        }
    }

    @Test
    void refusesAWrongApproval() {
        assertThatThrownBy(() -> approve("wrong")).isInstanceOf(ProviderException.class);
    }

    @Test
    void neverShowsWhatOpensTheData() {
        ProviderGrant grant = approve("code");
        assertThat(grant.accessToken()).isNotBlank();
        assertThat(grant.toString()).doesNotContain(grant.accessToken());
        assertThat(grant.reference()).isNotEqualTo(grant.accessToken());
    }

    @Test
    void reportsAccountsAndBalancesInWholeUnits() {
        ProviderGrant grant = approve("code");
        List<ProviderAccount> accounts = provider.accounts(access(ConsentScope.READ_ACCOUNTS), grant);
        assertThat(accounts).singleElement().satisfies(account -> {
            assertThat(account.providerAccountId()).isEqualTo("A1");
            assertThat(account.type()).isEqualTo(AccountType.BANK);
            assertThat(account.currency()).isEqualTo("GHS");
        });
        var balance = provider.balance(access(ConsentScope.READ_BALANCES), grant, "A1");
        assertThat(balance.current()).isEqualByComparingTo("120.50");
        assertThat(balance.currency()).isEqualTo("GHS");
    }

    @Test
    void reportsEveryLineOnceWithMoneyOutNegative() {
        TransactionPage read = read(approve("code"), null);
        assertThat(read.transactions()).extracting(ProviderTransaction::providerTransactionId)
                .containsExactlyInAnyOrder("L1", "L2", "L3");
        ProviderTransaction first = line(read, "L1");
        assertThat(first.amount()).isEqualByComparingTo("-20.50");
        assertThat(first.occurredOn()).isEqualTo(TODAY.minusDays(3));
        assertThat(first.reference()).isEqualTo("R1");
        assertThat(line(read, "L2").amount()).isEqualByComparingTo("100");
        assertThat(line(read, "L3").pending()).isTrue();
        assertThat(line(read, "L1").pending()).isFalse();
    }

    @Test
    void showsLaterChangesAndWithdrawals() {
        ProviderGrant grant = approve("code");
        TransactionPage before = read(grant, null);
        changeLines();
        TransactionPage after = read(grant, before.position());

        assertThat(line(after, "L1").amount()).isEqualByComparingTo("-21.50");
        assertThat(after.transactions()).extracting(ProviderTransaction::providerTransactionId).doesNotContain("L2");
        if (provider.capabilities().incremental()) {
            assertThat(before.position()).isNotBlank();
            assertThat(after.removed()).containsExactly("L2");
        } else {
            assertThat(before.position()).isNull();
            assertThat(after.removed()).isEmpty();
            assertThat(after.transactions()).extracting(ProviderTransaction::providerTransactionId).contains("L3");
        }
    }

    @Test
    void renewsAccessOrSaysThatItEnded() {
        ProviderGrant grant = approve("code");
        try {
            ProviderGrant renewed = provider.refresh(access(ConsentScope.READ_ACCOUNTS), grant);
            assertThat(provider.accounts(access(ConsentScope.READ_ACCOUNTS), renewed)).isNotEmpty();
            assertThat(renewed.reference()).isEqualTo(grant.reference());
        } catch (ProviderException exception) {
            assertThat(exception.problem()).isEqualTo(Problem.AUTHORIZATION_ENDED);
        }
    }

    @Test
    void nothingCanBeReadAfterAccessWasGivenBack() {
        ProviderGrant grant = approve("code");
        provider.revoke(grant);
        assertThatThrownBy(() -> provider.accounts(access(ConsentScope.READ_ACCOUNTS), grant))
                .isInstanceOfSatisfying(ProviderException.class,
                        exception -> assertThat(exception.problem()).isEqualTo(Problem.AUTHORIZATION_ENDED));
    }

    @Test
    void refusesANotificationThatIsNotSigned() {
        assertThat(provider.verifyNotification(new HttpHeaders(), "anything".getBytes())).isEmpty();
    }

    private ProviderGrant approve(String code) {
        return provider.completeAuthorization(access(ConsentScope.READ_ACCOUNTS),
                new AuthorizationAnswer(code, null, request().returnTo(), "verifier"));
    }

    private TransactionPage read(ProviderGrant grant, String position) {
        List<ProviderTransaction> lines = new ArrayList<>();
        List<String> removed = new ArrayList<>();
        String cursor = position;
        for (int page = 0; page < 20; page++) {
            TransactionPage answer = provider.transactions(
                    access(ConsentScope.READ_TRANSACTIONS), grant, "A1", TODAY.minusDays(30), cursor);
            lines.addAll(answer.transactions());
            removed.addAll(answer.removed());
            cursor = answer.nextCursor();
            if (cursor == null) {
                return new TransactionPage(lines, removed, null, answer.position());
            }
        }
        throw new AssertionError("The pages never end");
    }

    private static ProviderTransaction line(TransactionPage page, String id) {
        return page.transactions().stream().filter(line -> id.equals(line.providerTransactionId()))
                .findFirst().orElseThrow();
    }

    private AuthorizedAccess access(ConsentScope scope) {
        return TestAccess.to(provider.code(), scope);
    }

    private AuthorizationRequest request() {
        return new AuthorizationRequest(null, provider.scopes(), URI.create("https://finwatch.test/accounts/connected"),
                "the-state", "challenge");
    }
}
