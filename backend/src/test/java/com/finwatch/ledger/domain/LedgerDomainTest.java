package com.finwatch.ledger.domain;

import com.finwatch.account.domain.AccountClass;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LedgerDomainTest {

    @Test
    void assetBalancesIncreaseWithDebitsAndDecreaseWithCredits() {
        LedgerAccount asset = financialLedgerAccount(AccountClass.ASSET, EntrySide.DEBIT);

        assertThat(asset.balanceDelta(EntrySide.DEBIT, new BigDecimal("125.50")))
                .isEqualByComparingTo("125.50");
        assertThat(asset.balanceDelta(EntrySide.CREDIT, new BigDecimal("25.50")))
                .isEqualByComparingTo("-25.50");
    }

    @Test
    void liabilityBalancesIncreaseWithCreditsAndDecreaseWithDebits() {
        LedgerAccount liability = financialLedgerAccount(AccountClass.LIABILITY, EntrySide.CREDIT);

        assertThat(liability.balanceDelta(EntrySide.CREDIT, new BigDecimal("400.00")))
                .isEqualByComparingTo("400.00");
        assertThat(liability.balanceDelta(EntrySide.DEBIT, new BigDecimal("75.00")))
                .isEqualByComparingTo("-75.00");
    }

    @Test
    void balancedJournalAcceptsEqualDebitsAndCreditsInOneCurrency() {
        LedgerJournal journal = new LedgerJournal(List.of(
                new LedgerEntry(UUID.randomUUID(), EntrySide.DEBIT, new BigDecimal("25.00000001"), "GHS"),
                new LedgerEntry(UUID.randomUUID(), EntrySide.CREDIT, new BigDecimal("25.00000001"), "GHS")));

        assertThat(journal.validateForPosting()).isEqualTo("GHS");
    }

    @Test
    void transferDebitsTheFirstAccountAndItsReversalSwapsBothSides() {
        LedgerAccount wallet = financialLedgerAccount(AccountClass.ASSET, EntrySide.DEBIT);
        LedgerAccount card = financialLedgerAccount(AccountClass.LIABILITY, EntrySide.CREDIT);
        BigDecimal amount = new BigDecimal("12.34");

        LedgerJournal journal = LedgerJournal.transfer(wallet, card, amount);
        LedgerJournal reversed = journal.reversed();

        assertThat(journal.entries()).extracting(LedgerEntry::side)
                .containsExactly(EntrySide.DEBIT, EntrySide.CREDIT);
        assertThat(reversed.entries()).extracting(LedgerEntry::side)
                .containsExactly(EntrySide.CREDIT, EntrySide.DEBIT);
        assertThat(reversed.entries()).extracting(LedgerEntry::ledgerAccountId)
                .containsExactly(wallet.id(), card.id());
        assertThat(reversed.validateForPosting()).isEqualTo(journal.validateForPosting());
    }

    @Test
    void journalRejectsUnbalancedAndCrossCurrencyEntries() {
        LedgerJournal unbalanced = new LedgerJournal(List.of(
                new LedgerEntry(UUID.randomUUID(), EntrySide.DEBIT, new BigDecimal("10.00"), "USD"),
                new LedgerEntry(UUID.randomUUID(), EntrySide.CREDIT, new BigDecimal("9.99"), "USD")));
        LedgerJournal crossCurrency = new LedgerJournal(List.of(
                new LedgerEntry(UUID.randomUUID(), EntrySide.DEBIT, new BigDecimal("10.00"), "USD"),
                new LedgerEntry(UUID.randomUUID(), EntrySide.CREDIT, new BigDecimal("10.00"), "GHS")));

        assertThatThrownBy(unbalanced::validateForPosting)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("debits must equal credits");
        assertThatThrownBy(crossCurrency::validateForPosting)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Cross-currency");
    }

    @Test
    void ledgerEntriesRejectNonPositiveAndOverPrecisionAmounts() {
        UUID accountId = UUID.randomUUID();

        assertThatThrownBy(() -> new LedgerEntry(accountId, EntrySide.DEBIT, BigDecimal.ZERO, "USD"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("positive");
        assertThatThrownBy(() -> new LedgerEntry(
                accountId, EntrySide.DEBIT, new BigDecimal("1.000000001"), "USD"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("DECIMAL(24, 8)");
    }

    @Test
    void openingBalanceCannotHaveIncomeOrExpenseCategory() {
        assertThatThrownBy(() -> new FinancialTransaction(
                UUID.randomUUID(),
                UUID.randomUUID(),
                TransactionType.OPENING_BALANCE,
                TransactionStatus.DRAFT,
                "Opening balance",
                Instant.now(),
                null,
                UUID.randomUUID(),
                UUID.randomUUID(),
                null,
                null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("cannot be categorized");
    }

    @Test
    void postingRequiresBalancedJournalAndPostedTransactionsCannotBePostedAgain() {
        FinancialTransaction draft = new FinancialTransaction(
                UUID.randomUUID(),
                UUID.randomUUID(),
                TransactionType.OPENING_BALANCE,
                TransactionStatus.DRAFT,
                "Opening balance",
                Instant.now(),
                null,
                UUID.randomUUID(),
                null,
                null,
                null);
        LedgerJournal journal = new LedgerJournal(List.of(
                new LedgerEntry(UUID.randomUUID(), EntrySide.DEBIT, new BigDecimal("5.00"), "USD"),
                new LedgerEntry(UUID.randomUUID(), EntrySide.CREDIT, new BigDecimal("5.00"), "USD")));

        FinancialTransaction posted = draft.post(Instant.now(), journal);

        assertThat(posted.status()).isEqualTo(TransactionStatus.POSTED);
        assertThatThrownBy(() -> posted.post(Instant.now(), journal))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Only draft");
    }

    private static LedgerAccount financialLedgerAccount(AccountClass accountClass, EntrySide normalSide) {
        return new LedgerAccount(
                UUID.randomUUID(),
                UUID.randomUUID(),
                accountClass,
                normalSide,
                "USD",
                UUID.randomUUID(),
                null);
    }
}
