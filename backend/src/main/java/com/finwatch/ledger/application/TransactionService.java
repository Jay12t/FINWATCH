package com.finwatch.ledger.application;

import com.finwatch.account.application.FinancialAccountService;
import com.finwatch.ledger.application.TransactionPostingService.PostingResult;
import com.finwatch.ledger.application.TransactionRepository.HistoryFilter;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

@Service
public class TransactionService {
    private final TransactionPostingService posting;
    private final TransactionRepository transactions;
    private final FinancialAccountService accounts;

    TransactionService(
            TransactionPostingService posting,
            TransactionRepository transactions,
            FinancialAccountService accounts) {
        this.posting = posting;
        this.transactions = transactions;
        this.accounts = accounts;
    }

    public RecordedTransaction record(RecordTransactionCommand command) {
        RecordTransactionCommand scoped = new RecordTransactionCommand(
                command.tenantId(),
                command.actorId(),
                IdempotentSubmission.clientKey(command.idempotencyKey()),
                command.type(),
                command.accountId(),
                command.amount(),
                command.currency(),
                command.categoryId(),
                command.description().trim(),
                command.occurredOn());
        return withRetry(() -> posting.record(scoped));
    }

    public RecordedTransaction reverse(UUID tenantId, UUID actorId, String idempotencyKey, UUID transactionId) {
        String key = IdempotentSubmission.clientKey(idempotencyKey);
        return withRetry(() -> posting.reverse(tenantId, actorId, key, transactionId));
    }

    @Transactional(readOnly = true)
    public TransactionView get(UUID tenantId, UUID transactionId) {
        return transactions.findView(tenantId, transactionId)
                .orElseThrow(() -> TransactionException.notFound("Transaction not found."));
    }

    @Transactional(readOnly = true)
    public HistoryPage history(UUID tenantId, HistoryFilter filter, int page, int size) {
        if (filter.accountId() != null) {
            try {
                accounts.get(tenantId, filter.accountId());
            } catch (FinancialAccountService.AccountNotFoundException exception) {
                throw TransactionException.notFound("Account not found.");
            }
        }
        return new HistoryPage(
                transactions.findHistory(tenantId, filter, size, (long) page * size),
                page,
                size,
                transactions.countHistory(tenantId, filter));
    }

    private static RecordedTransaction withRetry(Supplier<PostingResult> action) {
        PostingResult result = IdempotentSubmission.withRetry(action);
        return new RecordedTransaction(result.transaction(), result.replayed());
    }

    public record RecordedTransaction(TransactionView transaction, boolean replayed) {
    }

    public record HistoryPage(List<TransactionView> items, int page, int size, long totalItems) {
    }
}
