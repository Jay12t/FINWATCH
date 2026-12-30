package com.finwatch.ledger.application;

import com.finwatch.account.application.FinancialAccountService;
import com.finwatch.account.domain.AccountClass;
import com.finwatch.account.domain.AccountStatus;
import com.finwatch.account.domain.FinancialAccount;
import com.finwatch.ledger.application.TransactionRepository.StoredRequest;
import com.finwatch.ledger.domain.FinancialTransaction;
import com.finwatch.ledger.domain.LedgerAccount;
import com.finwatch.ledger.domain.LedgerJournal;
import com.finwatch.ledger.domain.TransactionStatus;
import com.finwatch.ledger.domain.TransactionType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * The only way application code moves money: a balanced journal plus the matching account balance
 * change. Callers own the database transaction and must lock the account before anything else.
 */
@Service
@Transactional(propagation = Propagation.MANDATORY)
public class LedgerPostingService {
    private static final LocalDate EARLIEST_DATE = LocalDate.of(1900, 1, 1);

    private final TransactionRepository transactions;
    private final FinancialAccountService accounts;

    LedgerPostingService(TransactionRepository transactions, FinancialAccountService accounts) {
        this.transactions = transactions;
        this.accounts = accounts;
    }

    public FinancialAccount lockAccount(UUID tenantId, UUID accountId) {
        try {
            return accounts.lockForPosting(tenantId, accountId);
        } catch (FinancialAccountService.AccountNotFoundException exception) {
            throw TransactionException.notFound("Account not found.");
        }
    }

    /**
     * Locks two different accounts. The order depends only on their IDs, so transfers running in
     * opposite directions wait for each other instead of deadlocking.
     */
    AccountPair lockAccounts(UUID tenantId, UUID sourceId, UUID destinationId) {
        if (sourceId.compareTo(destinationId) < 0) {
            FinancialAccount source = lockAccount(tenantId, sourceId);
            return new AccountPair(source, lockAccount(tenantId, destinationId));
        }
        FinancialAccount destination = lockAccount(tenantId, destinationId);
        return new AccountPair(lockAccount(tenantId, sourceId), destination);
    }

    /** Checks that a locked account can take part in a transfer in this currency. */
    public void requireTransferable(FinancialAccount account, String currency) {
        if (account.status() != AccountStatus.ACTIVE) {
            throw TransactionException.conflict("Choose an active account.");
        }
        if (account.accountClass() != AccountClass.ASSET) {
            throw TransactionException.invalid("Choose an account that holds money, not a debt.");
        }
        if (!account.currency().equals(currency)) {
            throw TransactionException.invalid(
                    "Choose an account that uses " + currency + ". This one uses " + account.currency() + ".");
        }
    }

    public void requireEnough(BigDecimal available, BigDecimal amount, String currency, String prefix) {
        if (available.compareTo(amount) < 0) {
            BigDecimal shown = available.stripTrailingZeros();
            throw TransactionException.conflict(prefix + currency + " "
                    + shown.setScale(Math.max(2, shown.scale())).toPlainString() + ".");
        }
    }

    /** Returns the transaction an identical earlier submission posted, if there is one. */
    public Optional<TransactionView> findReplay(UUID tenantId, String idempotencyKey, byte[] requestHash) {
        Optional<StoredRequest> stored = transactions.findByIdempotencyKey(tenantId, idempotencyKey);
        stored.ifPresent(request ->
                IdempotentSubmission.requireSameRequest(request.requestHash(), requestHash));
        return stored.map(request -> view(tenantId, request.transactionId()));
    }

    public void requirePastOrPresent(LocalDate occurredOn) {
        // One day of tolerance covers users whose local date is ahead of UTC.
        if (occurredOn.isBefore(EARLIEST_DATE)
                || occurredOn.isAfter(LocalDate.now(ZoneOffset.UTC).plusDays(1))) {
            throw TransactionException.invalid("Choose a date that is not in the future.");
        }
    }

    /** Posts an internal transfer between a locked financial account and a savings goal. */
    public TransactionView transferSavings(SavingsTransfer transfer, String idempotencyKey, byte[] requestHash) {
        LedgerAccount accountLedger =
                transactions.financialLedgerAccount(transfer.tenantId(), transfer.accountId());
        LedgerAccount goalLedger =
                transactions.savingsGoalLedgerAccount(transfer.tenantId(), transfer.savingsGoalId());
        return post(
                new FinancialTransaction(
                        UUID.randomUUID(),
                        transfer.tenantId(),
                        TransactionType.TRANSFER,
                        TransactionStatus.DRAFT,
                        transfer.description(),
                        transfer.occurredOn().atStartOfDay(ZoneOffset.UTC).toInstant(),
                        null,
                        transfer.actorId(),
                        null,
                        null,
                        null),
                transfer.toGoal()
                        ? LedgerJournal.transfer(goalLedger, accountLedger, transfer.amount())
                        : LedgerJournal.transfer(accountLedger, goalLedger, transfer.amount()),
                List.of(accountLedger),
                idempotencyKey,
                requestHash);
    }

    /** Posts the journal and applies its effect to every financial account it touches. */
    TransactionView post(
            FinancialTransaction draft,
            LedgerJournal journal,
            List<LedgerAccount> accountLedgers,
            String idempotencyKey,
            byte[] requestHash) {
        draft.post(Instant.now(), journal);
        transactions.post(draft, journal, accountLedgers.stream().map(LedgerAccount::financialAccountId).toList(), idempotencyKey, requestHash);

        for (LedgerAccount accountLedger : accountLedgers) {
            BigDecimal balanceChange = journal.entries().stream()
                    .filter(entry -> entry.ledgerAccountId().equals(accountLedger.id()))
                    .map(entry -> accountLedger.balanceDelta(entry.side(), entry.amount()))
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            try {
                if (draft.type() == TransactionType.REVERSAL) {
                    accounts.applyReversal(draft.tenantId(), accountLedger.financialAccountId(), balanceChange);
                } else {
                    accounts.applyBalanceChange(draft.tenantId(), accountLedger.financialAccountId(), balanceChange);
                }
            } catch (IllegalArgumentException exception) {
                throw TransactionException.invalid("This amount would make the account balance too large to store.");
            }
        }
        return view(draft.tenantId(), draft.id());
    }

    /** Records a change that moves no money in the append-only audit trail. */
    public void audit(UUID tenantId, UUID actorId, String action, Map<String, String> details) {
        transactions.audit(tenantId, actorId, action, details);
    }

    private TransactionView view(UUID tenantId, UUID transactionId) {
        return transactions.findView(tenantId, transactionId)
                .orElseThrow(() -> TransactionException.notFound("Transaction not found."));
    }

    record AccountPair(FinancialAccount source, FinancialAccount destination) {
    }

    public record SavingsTransfer(
            UUID tenantId,
            UUID actorId,
            UUID savingsGoalId,
            UUID accountId,
            boolean toGoal,
            BigDecimal amount,
            String description,
            LocalDate occurredOn) {
    }
}
