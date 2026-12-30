package com.finwatch.ledger.application;

import com.finwatch.account.domain.AccountStatus;
import com.finwatch.account.domain.FinancialAccount;
import com.finwatch.ledger.application.LedgerPostingService.AccountPair;
import com.finwatch.ledger.application.StatementImportRepository.ImportedRecord;
import com.finwatch.ledger.application.StatementImportService.ImportCommand;
import com.finwatch.ledger.application.StatementImportService.ImportLine;
import com.finwatch.ledger.application.StatementImportService.ImportResult;
import com.finwatch.ledger.application.StatementImportService.ImportedTransfer;
import com.finwatch.ledger.application.StatementImportService.Line;
import com.finwatch.ledger.application.StatementImportService.Removal;
import com.finwatch.ledger.application.StatementImportService.Slot;
import com.finwatch.ledger.domain.EntrySide;
import com.finwatch.ledger.domain.FinancialTransaction;
import com.finwatch.ledger.domain.LedgerAccount;
import com.finwatch.ledger.domain.LedgerJournal;
import com.finwatch.ledger.domain.SystemAccountCode;
import com.finwatch.ledger.domain.TransactionCategory;
import com.finwatch.ledger.domain.TransactionStatus;
import com.finwatch.ledger.domain.TransactionType;
import org.springframework.stereotype.Service;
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
 * Posts one journal and its balance change in a single database transaction. The financial account
 * row is locked first, so concurrent postings to an account are applied one after another.
 */
@Service
@Transactional
class TransactionPostingService {
    private static final int DESCRIPTION_MAX_LENGTH = 500;

    private final TransactionRepository transactions;
    private final TransactionCategoryRepository categories;
    private final StatementImportRepository imports;
    private final LedgerPostingService ledger;

    TransactionPostingService(
            TransactionRepository transactions,
            TransactionCategoryRepository categories,
            StatementImportRepository imports,
            LedgerPostingService ledger) {
        this.transactions = transactions;
        this.categories = categories;
        this.imports = imports;
        this.ledger = ledger;
    }

    PostingResult record(RecordTransactionCommand command) {
        SystemAccountCode systemCode = systemCodeFor(command.type());
        byte[] requestHash = IdempotentSubmission.hash(
                command.type(),
                command.actorId(),
                command.accountId(),
                command.amount().stripTrailingZeros().toPlainString(),
                command.currency(),
                command.categoryId(),
                command.occurredOn(),
                command.description());

        FinancialAccount account = ledger.lockAccount(command.tenantId(), command.accountId());
        Optional<TransactionView> replay =
                ledger.findReplay(command.tenantId(), command.idempotencyKey(), requestHash);
        if (replay.isPresent()) {
            return new PostingResult(replay.get(), true);
        }

        if (account.status() != AccountStatus.ACTIVE) {
            throw TransactionException.conflict("Activate this account before recording transactions on it.");
        }
        if (!account.currency().equals(command.currency())) {
            throw TransactionException.invalid("This account uses " + account.currency()
                    + ". Record the transaction in that currency.");
        }
        ledger.requirePastOrPresent(command.occurredOn());
        validateCategory(command);

        LedgerAccount accountLedger = transactions.financialLedgerAccount(command.tenantId(), account.id());
        LedgerAccount systemLedger =
                transactions.systemLedgerAccount(command.tenantId(), account.currency(), systemCode);
        LedgerJournal journal = command.type() == TransactionType.INCOME
                ? LedgerJournal.transfer(accountLedger, systemLedger, command.amount())
                : LedgerJournal.transfer(systemLedger, accountLedger, command.amount());
        TransactionView posted = ledger.post(
                new FinancialTransaction(
                        UUID.randomUUID(),
                        command.tenantId(),
                        command.type(),
                        TransactionStatus.DRAFT,
                        command.description(),
                        command.occurredOn().atStartOfDay(ZoneOffset.UTC).toInstant(),
                        null,
                        command.actorId(),
                        command.categoryId(),
                        null,
                        null),
                journal,
                List.of(accountLedger),
                command.idempotencyKey(),
                requestHash);
        return new PostingResult(posted, false);
    }

    /** Records every new line in one database transaction, so a statement is never half imported. */
    ImportResult importStatement(ImportCommand command) {
        FinancialAccount account = ledger.lockAccount(command.tenantId(), command.accountId());
        BigDecimal change = BigDecimal.ZERO;
        LocalDate earliest = null;
        int imported = 0;
        for (ImportLine item : command.lines()) {
            Line line = item.line();
            Slot slot = StatementImportService.slot(
                    transactions, imports, command.tenantId(), command.accountId(), line.source());
            if (slot.transactionId().isPresent()) {
                continue;
            }
            record(new RecordTransactionCommand(
                    command.tenantId(), command.actorId(), slot.key(), line.type(), command.accountId(), line.amount(),
                    command.currency(), item.categoryId(), item.description().trim(), line.occurredOn()));
            change = line.type() == TransactionType.INCOME
                    ? change.add(line.amount()) : change.subtract(line.amount());
            earliest = earliest == null || line.occurredOn().isBefore(earliest) ? line.occurredOn() : earliest;
            imported++;
        }
        if (imported > 0) {
            if (command.keepBalance() && change.signum() != 0) {
                correctBalance(command.tenantId(), command.actorId(), account, change.negate(), earliest);
            }
            ledger.audit(command.tenantId(), command.actorId(), "STATEMENT_IMPORTED", Map.of(
                    "financialAccountId", command.accountId().toString(),
                    "imported", String.valueOf(imported),
                    "balanceKept", String.valueOf(command.keepBalance())));
        }
        return new ImportResult(imported, command.lines().size() - imported,
                ledger.lockAccount(command.tenantId(), command.accountId()).currentBalance());
    }

    /**
     * Cancels everything an import recorded that was not reversed since, on the day each happened, so that past
     * balances are right too. With the balance correction undone as well, the balance is as if it was never imported.
     */
    Removal removeImport(UUID tenantId, UUID actorId, UUID importId) {
        UUID accountId = imports.findAccountId(tenantId, importId)
                .orElseThrow(() -> TransactionException.notFound("Imported statement not found."));
        if (ledger.lockAccount(tenantId, accountId).status() == AccountStatus.ARCHIVED) {
            throw TransactionException.conflict("Restore this account before deleting a statement from it.");
        }
        List<ImportedRecord> records = imports.findRecords(tenantId, importId);
        if (records.stream().anyMatch(ImportedRecord::claimed)) {
            throw TransactionException.conflict(
                    "Your connected bank reported some of these too, so this statement cannot be deleted.");
        }
        for (ImportedRecord record : records) {
            TransactionView original = transactions.findView(tenantId, record.transactionId()).orElseThrow();
            postReversal(tenantId, actorId, "import-removal:" + original.id(), original,
                    original.occurredOn().atStartOfDay(ZoneOffset.UTC).toInstant());
        }
        int removed = (int) records.stream().filter(ImportedRecord::line).count();
        if (removed > 0) {
            ledger.audit(tenantId, actorId, "STATEMENT_REMOVED", Map.of(
                    "financialAccountId", accountId.toString(),
                    "statementImportId", importId.toString(),
                    "removed", String.valueOf(removed)));
        }
        return new Removal(removed, ledger.lockAccount(tenantId, accountId).currentBalance());
    }

    /**
     * Posts the difference before the first imported line. The balance the person entered already included
     * those lines, so it is the money they started with that was different.
     */
    private void correctBalance(
            UUID tenantId, UUID actorId, FinancialAccount account, BigDecimal difference, LocalDate occurredOn) {
        LedgerAccount accountLedger = transactions.financialLedgerAccount(tenantId, account.id());
        LedgerAccount adjustments = transactions.systemLedgerAccount(
                tenantId, account.currency(), SystemAccountCode.BALANCE_ADJUSTMENT);
        UUID id = UUID.randomUUID();
        ledger.post(
                new FinancialTransaction(
                        id,
                        tenantId,
                        TransactionType.BALANCE_ADJUSTMENT,
                        TransactionStatus.DRAFT,
                        "Starting balance corrected for imported statement",
                        occurredOn.atStartOfDay(ZoneOffset.UTC).toInstant(),
                        null,
                        actorId,
                        null,
                        null,
                        null),
                difference.signum() > 0
                        ? LedgerJournal.transfer(accountLedger, adjustments, difference)
                        : LedgerJournal.transfer(adjustments, accountLedger, difference.negate()),
                List.of(accountLedger),
                "statement-balance:" + id,
                IdempotentSubmission.hash("STATEMENT_BALANCE", id));
    }

    PostingResult transfer(TransferCommand command) {
        return transfer(command, true);
    }

    /** @param checkBalance false when the institution reports that the money has already moved */
    private PostingResult transfer(TransferCommand command, boolean checkBalance) {
        if (command.sourceAccountId().equals(command.destinationAccountId())) {
            throw TransactionException.invalid("Choose two different accounts.");
        }
        byte[] requestHash = IdempotentSubmission.hash(
                TransactionType.TRANSFER,
                command.actorId(),
                command.sourceAccountId(),
                command.destinationAccountId(),
                command.amount().stripTrailingZeros().toPlainString(),
                command.currency(),
                command.occurredOn(),
                // The length keeps the two free-text fields apart.
                command.reference() == null ? -1 : command.reference().length(),
                command.reference(),
                command.description());

        AccountPair pair =
                ledger.lockAccounts(command.tenantId(), command.sourceAccountId(), command.destinationAccountId());
        Optional<TransactionView> replay =
                ledger.findReplay(command.tenantId(), command.idempotencyKey(), requestHash);
        if (replay.isPresent()) {
            return new PostingResult(replay.get(), true);
        }

        ledger.requireTransferable(pair.source(), command.currency());
        ledger.requireTransferable(pair.destination(), command.currency());
        ledger.requirePastOrPresent(command.occurredOn());
        if (checkBalance) {
            ledger.requireEnough(
                    pair.source().currentBalance(), command.amount(), command.currency(), "This account has only ");
        }

        LedgerAccount source = transactions.financialLedgerAccount(command.tenantId(), pair.source().id());
        LedgerAccount destination = transactions.financialLedgerAccount(command.tenantId(), pair.destination().id());
        TransactionView posted = ledger.post(
                new FinancialTransaction(
                        UUID.randomUUID(),
                        command.tenantId(),
                        TransactionType.TRANSFER,
                        TransactionStatus.DRAFT,
                        command.description() == null
                                ? limit("Transfer from " + pair.source().name() + " to " + pair.destination().name())
                                : command.description(),
                        command.occurredOn().atStartOfDay(ZoneOffset.UTC).toInstant(),
                        null,
                        command.actorId(),
                        null,
                        command.reference(),
                        null),
                LedgerJournal.transfer(destination, source, command.amount()),
                List.of(source, destination),
                command.idempotencyKey(),
                requestHash);
        return new PostingResult(posted, false);
    }

    /** Records one move between two connected accounts, which both institutions reported. */
    UUID importTransfer(ImportedTransfer imported) {
        TransferCommand move = imported.transfer();
        PostingResult result = transfer(move, false);
        if (!result.replayed()) {
            if (imported.keepSourceBalance()) {
                correctBalance(move.tenantId(), move.actorId(),
                        ledger.lockAccount(move.tenantId(), move.sourceAccountId()), move.amount(), move.occurredOn());
            }
            if (imported.keepDestinationBalance()) {
                correctBalance(move.tenantId(), move.actorId(),
                        ledger.lockAccount(move.tenantId(), move.destinationAccountId()),
                        move.amount().negate(), move.occurredOn());
            }
        }
        return result.transaction().id();
    }

    /** Reverses a record the institution corrected or withdrew. One that is already reversed stays as it is. */
    void undoImported(UUID tenantId, UUID actorId, UUID transactionId, boolean keepBalance) {
        TransactionView original = transactions.findView(tenantId, transactionId)
                .orElseThrow(() -> TransactionException.notFound("Transaction not found."));
        if (original.reversedByTransactionId() != null) {
            return;
        }
        reverse(tenantId, actorId, "external-reversal:" + transactionId, transactionId);
        if (keepBalance) {
            BigDecimal effect = original.accountSide() == EntrySide.DEBIT
                    ? original.amount() : original.amount().negate();
            correctBalance(tenantId, actorId, ledger.lockAccount(tenantId, original.accountId()),
                    effect, original.occurredOn());
        }
    }

    PostingResult reverse(UUID tenantId, UUID actorId, String idempotencyKey, UUID transactionId) {
        byte[] requestHash = IdempotentSubmission.hash("REVERSAL", actorId, transactionId);
        TransactionView original = transactions.findView(tenantId, transactionId)
                .orElseThrow(() -> TransactionException.notFound("Transaction not found."));
        FinancialAccount account = ledger.lockAccount(tenantId, original.accountId());
        Optional<TransactionView> replay = ledger.findReplay(tenantId, idempotencyKey, requestHash);
        if (replay.isPresent()) {
            return new PostingResult(replay.get(), true);
        }

        if (!original.hasReversibleType()) {
            throw TransactionException.conflict("Only income and expense transactions can be reversed.");
        }
        if (original.reversedByTransactionId() != null) {
            throw TransactionException.conflict("This transaction has already been reversed.");
        }
        if (account.status() == AccountStatus.ARCHIVED) {
            throw TransactionException.conflict("Transactions on an archived account cannot be reversed.");
        }

        return new PostingResult(postReversal(tenantId, actorId, idempotencyKey, original, Instant.now()), false);
    }

    private TransactionView postReversal(
            UUID tenantId, UUID actorId, String idempotencyKey, TransactionView original, Instant occurredAt) {
        return ledger.post(
                new FinancialTransaction(
                        UUID.randomUUID(),
                        tenantId,
                        TransactionType.REVERSAL,
                        TransactionStatus.DRAFT,
                        limit("Reversal of " + original.description()),
                        occurredAt,
                        null,
                        actorId,
                        original.categoryId(),
                        null,
                        original.id()),
                transactions.findJournal(tenantId, original.id()).reversed(),
                List.of(transactions.financialLedgerAccount(tenantId, original.accountId())),
                idempotencyKey,
                IdempotentSubmission.hash("REVERSAL", actorId, original.id()));
    }

    private void validateCategory(RecordTransactionCommand command) {
        if (command.categoryId() == null) {
            return;
        }
        TransactionCategory category = categories.findById(command.tenantId(), command.categoryId())
                .orElseThrow(() -> TransactionException.notFound("Category not found."));
        if (category.status() != TransactionCategory.Status.ACTIVE) {
            throw TransactionException.conflict("This category has been removed. Choose another one.");
        }
        if (!category.kind().name().equals(command.type().name())) {
            throw TransactionException.invalid("Choose a category that matches the transaction type.");
        }
    }

    private static SystemAccountCode systemCodeFor(TransactionType type) {
        return switch (type) {
            case INCOME -> SystemAccountCode.INCOME;
            case EXPENSE -> SystemAccountCode.EXPENSE;
            default -> throw TransactionException.invalid("Choose income or expense.");
        };
    }

    private static String limit(String description) {
        return description.length() <= DESCRIPTION_MAX_LENGTH
                ? description
                : description.substring(0, DESCRIPTION_MAX_LENGTH);
    }

    record PostingResult(TransactionView transaction, boolean replayed) {
    }
}
