package com.finwatch.ledger.application;

import com.finwatch.account.application.FinancialAccountService;
import com.finwatch.ledger.application.TransactionRepository.HistoryFilter;
import com.finwatch.ledger.domain.EntrySide;
import com.finwatch.ledger.domain.TransactionType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Records the transactions a person chose from their own statement. The file is read in the browser and
 * never reaches the server. Each line has a key made from its original text, so the same line cannot be
 * recorded twice, even from another statement that overlaps the first.
 */
@Service
public class StatementImportService {
    private static final int MAX_COMPARED = 5000;

    private final TransactionPostingService posting;
    private final TransactionRepository transactions;
    private final FinancialAccountService accounts;

    StatementImportService(
            TransactionPostingService posting,
            TransactionRepository transactions,
            FinancialAccountService accounts) {
        this.posting = posting;
        this.transactions = transactions;
        this.accounts = accounts;
    }

    /** Says which lines are already recorded, in the order they were given. */
    @Transactional(readOnly = true)
    public List<LineStatus> check(UUID tenantId, UUID accountId, List<Line> lines) {
        try {
            accounts.get(tenantId, accountId);
        } catch (FinancialAccountService.AccountNotFoundException exception) {
            throw TransactionException.notFound("Account not found.");
        }
        List<Boolean> imported = lines.stream()
                .map(line -> transactions.findByIdempotencyKey(tenantId, lineKey(accountId, line.source())).isPresent())
                .toList();
        List<Movement> recorded = recorded(tenantId, accountId, lines);
        // Lines imported earlier account for their own records, so they cannot also match a new line.
        for (int index = 0; index < lines.size(); index++) {
            if (imported.get(index)) {
                recorded.remove(Movement.of(lines.get(index)));
            }
        }
        List<LineStatus> statuses = new ArrayList<>();
        for (int index = 0; index < lines.size(); index++) {
            statuses.add(imported.get(index) ? LineStatus.IMPORTED
                    : recorded.remove(Movement.of(lines.get(index))) ? LineStatus.POSSIBLE_DUPLICATE
                    : LineStatus.NEW);
        }
        return statuses;
    }

    /** Records every line or none. */
    public ImportResult record(ImportCommand command) {
        return IdempotentSubmission.withRetry(() -> posting.importStatement(command));
    }

    /** The record made from this line, if there is one. */
    public Optional<UUID> findImported(UUID tenantId, UUID accountId, String source) {
        return transactions.findByIdempotencyKey(tenantId, lineKey(accountId, source))
                .map(TransactionRepository.StoredRequest::transactionId);
    }

    /** @return the ID of the transfer, which is recorded once however often this is called */
    public UUID recordTransfer(ImportedTransfer transfer) {
        return posting.importTransfer(transfer);
    }

    /** Reverses an imported income or expense. {@code keepBalance} is the same as when it was imported. */
    public void undo(UUID tenantId, UUID actorId, UUID transactionId, boolean keepBalance) {
        posting.undoImported(tenantId, actorId, transactionId, keepBalance);
    }

    static String lineKey(UUID accountId, String source) {
        return "statement:" + HexFormat.of().formatHex(IdempotentSubmission.hash(accountId, source));
    }

    private List<Movement> recorded(UUID tenantId, UUID accountId, List<Line> lines) {
        LocalDate from = lines.stream().map(Line::occurredOn).min(LocalDate::compareTo).orElseThrow();
        LocalDate to = lines.stream().map(Line::occurredOn).max(LocalDate::compareTo).orElseThrow();
        return new ArrayList<>(transactions
                .findHistory(tenantId, new HistoryFilter(accountId, null, from, to, false), MAX_COMPARED, 0)
                .stream()
                .filter(view -> view.reversedByTransactionId() == null
                        && (view.hasReversibleType() || view.type() == TransactionType.TRANSFER))
                .map(view -> new Movement(
                        view.occurredOn(), view.accountSide() == EntrySide.DEBIT, view.amount().stripTrailingZeros()))
                .toList());
    }

    public enum LineStatus {
        NEW,
        IMPORTED,
        POSSIBLE_DUPLICATE
    }

    /** @param source the line as it was printed, which identifies it whatever the person changes later */
    public record Line(TransactionType type, BigDecimal amount, LocalDate occurredOn, String source) {
    }

    public record ImportLine(Line line, UUID categoryId, String description) {
    }

    /** @param keepBalance leaves the balance as it is, because it already includes these transactions */
    public record ImportCommand(
            UUID tenantId,
            UUID actorId,
            UUID accountId,
            String currency,
            boolean keepBalance,
            List<ImportLine> lines) {
    }

    /** @param skipped lines that had been imported before */
    public record ImportResult(int imported, int skipped, BigDecimal balance) {
    }

    /** The balance flags mean the same as in {@link ImportCommand}, for each side. */
    public record ImportedTransfer(
            TransferCommand transfer, boolean keepSourceBalance, boolean keepDestinationBalance) {
    }

    private record Movement(LocalDate day, boolean incoming, BigDecimal amount) {
        private static Movement of(Line line) {
            return new Movement(
                    line.occurredOn(), line.type() == TransactionType.INCOME, line.amount().stripTrailingZeros());
        }
    }
}
